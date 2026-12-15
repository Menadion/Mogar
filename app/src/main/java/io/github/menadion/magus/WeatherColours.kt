package io.github.menadion.magus

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.maplibre.android.module.http.HttpRequestUtil
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor

// Makes Meteosat look like Himawari. EUMETSAT's map server only hands out plain grey, and NASA's
// Himawari comes already coloured (grey, then blue, green, yellow, red as cloud tops get colder),
// so with no help the map would show two different weathers meeting at 65E (M, 2026-12-15: "the
// mismatched looks"). MapLibre 13.6.1 has no way to recolour a raster layer itself, so the colour
// goes on as each tile is downloaded: MapLibre is handed a download client with one extra step,
// which touches EUMETSAT's tiles and passes every other request through untouched. The coloured
// tile is what MapLibre caches, so the work is done once per tile, not once per frame drawn.
object WeatherColours {
    private const val EUMETSAT_HOST = "view.eumetsat.int"
    private val PNG = "image/png".toMediaType()

    // MapLibre's own default client allows 20 requests at a time to one host (read off 13.6.1's
    // HttpRequestImpl). Handing it a client replaces that one, so the same limit is set here.
    private const val MAX_REQUESTS_PER_HOST = 20

    private var installed = false

    // Call before the first map is made; later calls (the activity made again) do nothing. Every
    // map in the app (the main one, the group radius picker) shares the one client.
    fun install() {
        if (installed) return
        installed = true
        val client = OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = MAX_REQUESTS_PER_HOST })
            .addInterceptor { chain -> WeatherTraffic.count(chain) { recolour(chain) } }
            .build()
        HttpRequestUtil.setOkHttpClient(client)
    }

    private fun recolour(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        val url = request.url
        if (url.host != EUMETSAT_HOST) return response
        val layer = url.queryParameter("layers")
        if (layer != Eumetsat.METEOSAT_LAYER && layer != Eumetsat.RAIN_LAYER) return response
        if (!response.isSuccessful) return response
        val box = url.queryParameter("bbox")?.split(",")?.mapNotNull { it.toDoubleOrNull() }
        if (box == null || box.size != 4) return response
        val body = response.body ?: return response
        // Reading the body uses it up, so from here a response always goes back with these bytes:
        // coloured if that worked, the original if it did not.
        val bytes = body.bytes()
        val degrees = Box(lonOf(box[0]), latOf(box[1]), lonOf(box[2]), latOf(box[3]))
        val coloured = runCatching {
            if (layer == Eumetsat.METEOSAT_LAYER) recolourPng(bytes) { recolourPixels(it, w(it), degrees) }
            else {
                val radar = radarCoverage(box[0], box[2], box[3])
                recolourPng(bytes) { recolourRainPixels(it, w(it), degrees, radar) }
            }
        }.getOrNull()
        return response.newBuilder()
            .body((coloured ?: bytes).toResponseBody(PNG))
            .removeHeader("Content-Length")
            .build()
    }

    // A tile's edges in degrees.
    data class Box(val west: Double, val south: Double, val east: Double, val north: Double)

    private const val EARTH_HALF = 20037508.342789244 // web-mercator metres from 0 to 180E

    // Web-mercator metres to degrees of longitude, and of latitude.
    fun lonOf(mercatorX: Double): Double = mercatorX / EARTH_HALF * 180.0
    fun latOf(mercatorY: Double): Double = Math.toDegrees(2 * atan(exp(mercatorY / EARTH_HALF * PI)) - PI / 2)

    // How far from the point under the satellite (0N 0E) Meteosat is still worth showing. Past it
    // the satellite looks through so much air that everything reads as freezing cloud, and the
    // table paints it red: measured 2026-12-15 14:00Z, the share of red pixels runs 10 to 17% out
    // to 74 degrees, then 32, 43, 54, 60% from 75 to 78. Beyond the line is plain map (the Arctic,
    // the far Atlantic, the Southern Ocean); Libya is at 34 degrees (M, 2026-12-15: "Cut at 74°").
    const val EDGE_DEGREES = 74.0
    private val EDGE_COS = cos(Math.toRadians(EDGE_DEGREES))

    // Tiles are square, so a tile's width is the square root of its pixel count.
    private fun w(pixels: IntArray) = kotlin.math.sqrt(pixels.size.toDouble()).toInt()

    private fun recolourPng(png: ByteArray, paint: (IntArray) -> Unit): ByteArray? {
        val bitmap = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
        val w = bitmap.width
        val h = bitmap.height
        if (w != h) return null
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h) // straight (not premultiplied) ARGB
        bitmap.recycle()
        paint(pixels)
        val out = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        val stream = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.PNG, 100, stream)
        out.recycle()
        return stream.toByteArray()
    }

    // Each grey pixel becomes the Himawari colour for the same cloud-top temperature, keeping its
    // transparency (the edge of the satellite's view is see-through). Two more cuts go see-through:
    // every pixel east of 65E, so Meteosat stops exactly where Himawari takes over, at every zoom
    // (M, 2026-12-15: "65°E exact"; the map's own fence only works in whole tiles), and every pixel
    // past EDGE_DEGREES from under the satellite.
    fun recolourPixels(pixels: IntArray, width: Int, box: Box) =
        paint(pixels, width, box, null) { CLOUD[(it shr 16) and 0xFF] }

    // Rain the same way, with its own colours, and one more cut: wherever RainViewer has radar, the
    // radar shows the rain and this goes see-through, so no place gets two rains (M, 2026-12-15).
    fun recolourRainPixels(pixels: IntArray, width: Int, box: Box, radar: Coverage?) =
        paint(pixels, width, box, radar, ::rainColour)

    private inline fun paint(pixels: IntArray, width: Int, box: Box, radar: Coverage?, colour: (Int) -> Int) {
        val height = pixels.size / width
        val cut = cutColumn(width, box.west, box.east)
        // Distance from 0N 0E, as its cosine: cos(lat) * cos(lon). One per column, one per row.
        val cosLon = DoubleArray(width) { cos(Math.toRadians(box.west + (it + 0.5) / width * (box.east - box.west))) }
        val ySouth = mercatorYOf(box.south)
        val yNorth = mercatorYOf(box.north)
        val cosLat = DoubleArray(height) { cos(Math.toRadians(latOf(yNorth - (it + 0.5) / height * (yNorth - ySouth)))) }
        for (i in pixels.indices) {
            val x = i % width
            val y = i / width
            val p = pixels[i]
            val alpha = p ushr 24
            pixels[i] = if (x >= cut || alpha == 0 || cosLat[y] * cosLon[x] < EDGE_COS) 0
            else if (radar != null && radar.covers(x, y, width, height)) 0
            else (alpha shl 24) or (colour(p) and 0xFFFFFF)
        }
    }

    // EUMETSAT draws rain with its own 11-step scale (style msg_h60b_h63, read off its legend), and
    // smooths between steps, so a pixel takes the step nearest its colour. Each step's rate went
    // through the radar formula (Marshall-Palmer, Z = 200 R^1.6) to a radar reading, and that
    // reading's colour in RainViewer's TWC scheme (the one Rain uses) is what it becomes: the same
    // rain is the same colour on either side of the radar's edge (M, 2026-12-15: "Keep, next").
    //                           mm/h:     0.58      1.47      2.47      3.97      5.96      8.46     12.45     17.45     24.95     39.55     49.6
    private val RAIN_FROM = intArrayOf(0xE3F4C0, 0xC6E8B3, 0xA2DAB7, 0x7ECCBA, 0x60C2BF, 0x41B7C4, 0x2FA4C2, 0x1D91BF, 0x2078B4, 0x225EA8, 0x0C2C85)
    private val RAIN_TO = intArrayOf(0x25A635, 0x0F6016, 0x0A4E0E, 0x033604, 0xFFFF00, 0xFFB200, 0xFA6500, 0xF03200, 0xE60000, 0xD20000, 0xCD0000)

    fun rainColour(p: Int): Int {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        var best = 0
        var bestD = Int.MAX_VALUE
        for (k in RAIN_FROM.indices) {
            val c = RAIN_FROM[k]
            val dr = r - ((c shr 16) and 0xFF)
            val dg = g - ((c shr 8) and 0xFF)
            val db = b - (c and 0xFF)
            val d = dr * dr + dg * dg + db * db
            if (d < bestD) { bestD = d; best = k }
        }
        return RAIN_TO[best]
    }

    // The map tile a box is, as "zoom/x/y" (x counted east from 180W, y south from the top of the
    // map), from the box's west, east and north edges in mercator metres. Rounded, because the box
    // MapLibre sends carries float noise. Null for a box with no width.
    fun tileAddress(westX: Double, eastX: Double, northY: Double): String? {
        val span = eastX - westX
        if (span <= 0) return null
        val z = kotlin.math.round(kotlin.math.ln(2 * EARTH_HALF / span) / kotlin.math.ln(2.0)).toInt()
        val x = kotlin.math.round((westX + EARTH_HALF) / span).toInt()
        val y = kotlin.math.round((EARTH_HALF - northY) / span).toInt()
        return "$z/$x/$y"
    }

    // Where RainViewer has radar, one tile's worth. RainViewer publishes its coverage as tiles on
    // the same grid as the map's: opaque black where there is no radar, see-through where there is.
    class Coverage(private val size: Int, private val covered: BooleanArray) {
        fun covers(x: Int, y: Int, width: Int, height: Int): Boolean =
            covered[(y * size / height) * size + x * size / width]
    }

    private const val COVERAGE = "https://tilecache.rainviewer.com/v2/coverage/0/256/"

    // Coverage only changes when a radar is added or lost, so a tile's is fetched once per run and
    // kept (a few hundred at most, at the zooms rain is fetched for). Its own client, without the
    // recolouring step: this is a RainViewer request, not a map tile.
    private val coverageClient by lazy { OkHttpClient() }
    private val coverageSeen = object : LinkedHashMap<String, Coverage>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Coverage>?) = size > 512
    }

    // Null when it cannot be had; the rain then shows in full on that tile, because over Libya a
    // doubled Europe is the smaller harm than no rain. Takes the tile's box in mercator metres.
    private fun radarCoverage(westX: Double, eastX: Double, northY: Double): Coverage? {
        val key = tileAddress(westX, eastX, northY) ?: return null
        synchronized(coverageSeen) { coverageSeen[key] }?.let { return it }
        val request = okhttp3.Request.Builder().url("$COVERAGE$key/0/0_0.png").build()
        val coverage = coverageClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val bytes = response.body?.bytes() ?: return null
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val size = bitmap.width
            if (bitmap.height != size) return null
            val pixels = IntArray(size * size)
            bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
            bitmap.recycle()
            Coverage(size, BooleanArray(pixels.size) { (pixels[it] ushr 24) < 128 })
        }
        synchronized(coverageSeen) { coverageSeen[key] = coverage }
        return coverage
    }

    // Degrees of latitude back to web-mercator metres: rows are evenly spaced in metres, not degrees.
    private fun mercatorYOf(lat: Double): Double =
        kotlin.math.ln(kotlin.math.tan(PI / 4 + Math.toRadians(lat) / 2)) * EARTH_HALF / PI

    // The first column whose centre lies east of the fence; the tile's width if none does.
    fun cutColumn(width: Int, westLon: Double, eastLon: Double): Int {
        if (eastLon <= westLon) return width
        val f = (Eumetsat.FENCE_EAST - westLon) / (eastLon - westLon) * width - 0.5
        return (floor(f).toInt() + 1).coerceIn(0, width)
    }

    // Meteosat grey level (0 = warmest, 255 = coldest, as EUMETSAT draws it) to the colour Himawari
    // shows for the same sky. Fitted 2026-12-15 by rank: over India at 05:30Z, both satellites'
    // pictures of the same place were sorted from warm to cold and paired up, so each grey takes
    // the Himawari colour at the same rank. Built on the Indian Ocean Meteosat; the 0E one this app
    // uses draws the same scale to within a few levels (checked over Arabia, 13:30Z the same day).
    // The rough steps (a slightly darker grey in among the warm ones, the dark reds at the very top)
    // are NASA's own colours landing where the ranks put them, not mistakes.
    private val CLOUD = intArrayOf(
        0xFF646464.toInt(), 0xFF606060.toInt(), 0xFF676767.toInt(), 0xFF676767.toInt(), // 0-3
        0xFF676767.toInt(), 0xFF626262.toInt(), 0xFF686868.toInt(), 0xFF686868.toInt(), // 4-7
        0xFF686868.toInt(), 0xFF686868.toInt(), 0xFF5A5A5A.toInt(), 0xFF696969.toInt(), // 8-11
        0xFF696969.toInt(), 0xFF696969.toInt(), 0xFF696969.toInt(), 0xFF696969.toInt(), // 12-15
        0xFF696969.toInt(), 0xFF6A6A6A.toInt(), 0xFF6A6A6A.toInt(), 0xFF6A6A6A.toInt(), // 16-19
        0xFF6C6C6C.toInt(), 0xFF6C6C6C.toInt(), 0xFF6D6D6D.toInt(), 0xFF6D6D6D.toInt(), // 20-23
        0xFF6E6E6E.toInt(), 0xFF707070.toInt(), 0xFF6F6F6F.toInt(), 0xFF717171.toInt(), // 24-27
        0xFF717171.toInt(), 0xFF727272.toInt(), 0xFF777777.toInt(), 0xFF777777.toInt(), // 28-31
        0xFF757575.toInt(), 0xFF757575.toInt(), 0xFF747474.toInt(), 0xFF747474.toInt(), // 32-35
        0xFF767676.toInt(), 0xFF767676.toInt(), 0xFF737373.toInt(), 0xFF737373.toInt(), // 36-39
        0xFF797979.toInt(), 0xFF797979.toInt(), 0xFF797979.toInt(), 0xFF7A7A7A.toInt(), // 40-43
        0xFF7A7A7A.toInt(), 0xFF7A7A7A.toInt(), 0xFF787878.toInt(), 0xFF7B7B7B.toInt(), // 44-47
        0xFF7B7B7B.toInt(), 0xFF7B7B7B.toInt(), 0xFF7D7D7D.toInt(), 0xFF7D7D7D.toInt(), // 48-51
        0xFF7D7D7D.toInt(), 0xFF7C7C7C.toInt(), 0xFF7E7E7E.toInt(), 0xFF7E7E7E.toInt(), // 52-55
        0xFF7E7E7E.toInt(), 0xFF7F7F7F.toInt(), 0xFF7F7F7F.toInt(), 0xFF808080.toInt(), // 56-59
        0xFF808080.toInt(), 0xFF828282.toInt(), 0xFF828282.toInt(), 0xFF848484.toInt(), // 60-63
        0xFF838383.toInt(), 0xFF838383.toInt(), 0xFF818181.toInt(), 0xFF818181.toInt(), // 64-67
        0xFF858585.toInt(), 0xFF858585.toInt(), 0xFF868686.toInt(), 0xFF868686.toInt(), // 68-71
        0xFF878787.toInt(), 0xFF878787.toInt(), 0xFF878787.toInt(), 0xFF888888.toInt(), // 72-75
        0xFF888888.toInt(), 0xFF888888.toInt(), 0xFF888888.toInt(), 0xFF8A8A8A.toInt(), // 76-79
        0xFF8A8A8A.toInt(), 0xFF898989.toInt(), 0xFF898989.toInt(), 0xFF8B8B8B.toInt(), // 80-83
        0xFF8B8B8B.toInt(), 0xFF8C8C8C.toInt(), 0xFF8C8C8C.toInt(), 0xFF8F8F8F.toInt(), // 84-87
        0xFF8F8F8F.toInt(), 0xFF8D8D8D.toInt(), 0xFF8D8D8D.toInt(), 0xFF909090.toInt(), // 88-91
        0xFF909090.toInt(), 0xFF8E8E8E.toInt(), 0xFF919191.toInt(), 0xFF919191.toInt(), // 92-95
        0xFF949494.toInt(), 0xFF939393.toInt(), 0xFF939393.toInt(), 0xFF959595.toInt(), // 96-99
        0xFF959595.toInt(), 0xFF929292.toInt(), 0xFF979797.toInt(), 0xFF999999.toInt(), // 100-103
        0xFF999999.toInt(), 0xFF9A9A9A.toInt(), 0xFF969696.toInt(), 0xFF969696.toInt(), // 104-107
        0xFF9C9C9C.toInt(), 0xFF9C9C9C.toInt(), 0xFF9E9E9E.toInt(), 0xFF9B9B9B.toInt(), // 108-111
        0xFF9B9B9B.toInt(), 0xFF989898.toInt(), 0xFF9D9D9D.toInt(), 0xFF9D9D9D.toInt(), // 112-115
        0xFFA1A1A1.toInt(), 0xFF9F9F9F.toInt(), 0xFF9F9F9F.toInt(), 0xFFA3A3A3.toInt(), // 116-119
        0xFFA3A3A3.toInt(), 0xFFA0A0A0.toInt(), 0xFFA2A2A2.toInt(), 0xFFA2A2A2.toInt(), // 120-123
        0xFFA6A6A6.toInt(), 0xFFA5A5A5.toInt(), 0xFFA5A5A5.toInt(), 0xFFA4A4A4.toInt(), // 124-127
        0xFFA8A8A8.toInt(), 0xFFA8A8A8.toInt(), 0xFFA7A7A7.toInt(), 0xFF006CAE.toInt(), // 128-131
        0xFFAAAAAA.toInt(), 0xFFABABAB.toInt(), 0xFFABABAB.toInt(), 0xFFACACAC.toInt(), // 132-135
        0xFFACACAC.toInt(), 0xFFA9A9A9.toInt(), 0xFFA9A9A9.toInt(), 0xFFAEAEAE.toInt(), // 136-139
        0xFFB0B0B0.toInt(), 0xFFB0B0B0.toInt(), 0xFFADADAD.toInt(), 0xFFAFAFAF.toInt(), // 140-143
        0xFFAFAFAF.toInt(), 0xFFB2B2B2.toInt(), 0xFFB2B2B2.toInt(), 0xFFB4B4B4.toInt(), // 144-147
        0xFFB4B4B4.toInt(), 0xFFB5B5B5.toInt(), 0xFFB3B3B3.toInt(), 0xFFB3B3B3.toInt(), // 148-151
        0xFFB6B6B6.toInt(), 0xFFB6B6B6.toInt(), 0xFFB7B7B7.toInt(), 0xFFB7B7B7.toInt(), // 152-155
        0xFFB9B9B9.toInt(), 0xFFB9B9B9.toInt(), 0xFFB1B1B1.toInt(), 0xFFB1B1B1.toInt(), // 156-159
        0xFFB8B8B8.toInt(), 0xFFB8B8B8.toInt(), 0xFF0056A2.toInt(), 0xFFBABABA.toInt(), // 160-163
        0xFFBBBBBB.toInt(), 0xFFBBBBBB.toInt(), 0xFFBEBEBE.toInt(), 0xFF00CCE3.toInt(), // 164-167
        0xFFBFBFBF.toInt(), 0xFFBFBFBF.toInt(), 0xFFBCBCBC.toInt(), 0xFFBCBCBC.toInt(), // 168-171
        0xFFBDBDBD.toInt(), 0xFFBDBDBD.toInt(), 0xFF00D9EA.toInt(), 0xFFC0C0C0.toInt(), // 172-175
        0xFFC0C0C0.toInt(), 0xFF004C9D.toInt(), 0xFFC1C1C1.toInt(), 0xFFC1C1C1.toInt(), // 176-179
        0xFF006EAF.toInt(), 0xFFC4C4C4.toInt(), 0xFF00BFDC.toInt(), 0xFF0094C4.toInt(), // 180-183
        0xFFC2C2C2.toInt(), 0xFF00489A.toInt(), 0xFF00489B.toInt(), 0xFF0076B4.toInt(), // 184-187
        0xFF008CC0.toInt(), 0xFFC5C5C5.toInt(), 0xFF0066AB.toInt(), 0xFF00007D.toInt(), // 188-191
        0xFF00B2D5.toInt(), 0xFF00E6F1.toInt(), 0xFF00A0CB.toInt(), 0xFF004E9E.toInt(), // 192-195
        0xFF0080B9.toInt(), 0xFF00E3F0.toInt(), 0xFF002688.toInt(), 0xFF003590.toInt(), // 196-199
        0xFF00743F.toInt(), 0xFF0073B2.toInt(), 0xFF00554D.toInt(), 0xFF004599.toInt(), // 200-203
        0xFF005FA7.toInt(), 0xFF00137D.toInt(), 0xFF005C4A.toInt(), 0xFF000073.toInt(), // 204-207
        0xFF00A4CD.toInt(), 0xFF0067AC.toInt(), 0xFF004056.toInt(), 0xFF004057.toInt(), // 208-211
        0xFF009E2C.toInt(), 0xFF009630.toInt(), 0xFF00803A.toInt(), 0xFF003E57.toInt(), // 212-215
        0xFF00ACD2.toInt(), 0xFF00B1D5.toInt(), 0xFF007440.toInt(), 0xFF007D3B.toInt(), // 216-219
        0xFF00318E.toInt(), 0xFF00EA0A.toInt(), 0xFF46FF00.toInt(), 0xFF008139.toInt(), // 220-223
        0xFF1AFF00.toInt(), 0xFF008637.toInt(), 0xFF4DFF00.toInt(), 0xFF1BFF00.toInt(), // 224-227
        0xFF71FF00.toInt(), 0xFF6DFF00.toInt(), 0xFF66FF00.toInt(), 0xFFCCFF00.toInt(), // 228-231
        0xFF72FF00.toInt(), 0xFFC4FF00.toInt(), 0xFF00D613.toInt(), 0xFF6EFF00.toInt(), // 232-235
        0xFF3CFF00.toInt(), 0xFFB5FF00.toInt(), 0xFF0AFF00.toInt(), 0xFFA6FF00.toInt(), // 236-239
        0xFFE6FF00.toInt(), 0xFFFF8200.toInt(), 0xFFFFCC00.toInt(), 0xFFFF9400.toInt(), // 240-243
        0xFFFF4D00.toInt(), 0xFFFF6700.toInt(), 0xFFFFB900.toInt(), 0xFFFFC900.toInt(), // 244-247
        0xFFFF5100.toInt(), 0xFFFF4900.toInt(), 0xFF720000.toInt(), 0xFF9D0000.toInt(), // 248-251
        0xFF990000.toInt(), 0xFF2D0000.toInt(), 0xFF570000.toInt(), 0xFFAF0000.toInt(), // 252-255
    )
}
