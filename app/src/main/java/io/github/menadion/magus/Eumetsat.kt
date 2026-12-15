package io.github.menadion.magus

import java.net.HttpURLConnection
import java.net.URL

// Clouds over Libya. Himawari (see Rain) looks down on the Philippines and its picture runs out at
// about 60E, so from the Gulf westward the map had no satellite at all. Meteosat, parked over 0E,
// covers that half of the world: EUMETSAT's own map server, EUMETView, keyless, same 10.8 micron
// infrared channel (how cold each cloud top is). Under the EUMETSAT Data Policy an image like this
// is "Core" data, free for any use, on one condition: it is credited (About the map).
//
// It is a map server, not a tile server: it draws whatever box it is asked for. MapLibre fills in
// {bbox-epsg-3857} with each tile's own box, so to the map it looks like any other tile source.
object Eumetsat {
    private const val HOST = "https://view.eumetsat.int/geoserver"
    const val METEOSAT_LAYER = "msg_fes:ir108"

    // Rain for the same half of the world: H SAF's precipitation rate (h60b), worked out from
    // Meteosat and microwave satellites, every 15 minutes. A SAF product, so also "Core" (Article
    // 20). Shown only where RainViewer has no radar (M, 2026-12-15: "Only where no radar"), which
    // takes in Libya, the Sahara and Arabia; see WeatherColours.
    const val RAIN_LAYER = "msg_fes:h60b"

    // Rain is worked out on a grid of a few kilometres, so zoom 6 is already finer than the data;
    // past it MapLibre stretches the zoom-6 tile, like the radar past 7.
    const val RAIN_MAX_ZOOM = 6f

    // DEBUG BUILDS ONLY. A frame time here replaces the newest one for both EUMETSAT layers, so a
    // dry day can still be tested against real rain: "2023-09-10T18:00:00Z" is Storm Daniel over
    // eastern Libya, the night before Derna. Keep it null in anything committed.
    val DEBUG_PIN: String? = null

    // Meteosat's picture stops at 65E, where Himawari's takes over (M, 2026-12-15: one seam, fixed
    // at 65E at every zoom). West, south and north are the edges of what the satellite can see, so
    // the map never asks for a tile it would only draw empty. Bounds work in whole tiles: a tile
    // that straddles 65E still comes and draws in full.
    const val FENCE_WEST = -80f
    const val FENCE_SOUTH = -81f
    const val FENCE_EAST = 65f
    const val FENCE_NORTH = 81f

    private const val TIMEOUT_MS = 10_000

    // The newest frame time the server will vouch for, from the layer's own list of frames. Not
    // the newest slot that answers: asked for a frame it has not finished, the server answers 200
    // with the nearest older one, and that tile would then sit in the phone's cache for a week
    // under the wrong time (measured 2026-12-15). The list runs about 15 minutes behind what is
    // drawable, which is the price of never showing an old frame as a new one (M: "Frame list").
    //
    // Null when the list cannot be read. The caller then leaves Meteosat off and everything else
    // on (M, 2026-12-15: "Drop just Meteosat"). Blocking, so call it off the main thread.
    fun latestFrame(layer: String): String? = try {
        val (workspace, name) = layer.split(":", limit = 2)
        val url = "$HOST/$workspace/$name/ows?service=WMS&request=GetCapabilities&version=1.3.0"
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
        }
        try {
            if (connection.responseCode != 200) null
            else frameFromCapabilities(connection.inputStream.bufferedReader().readText())
        } finally {
            connection.disconnect()
        }
    } catch (e: java.io.IOException) {
        null
    }

    // The list names its newest frame as the time dimension's default:
    // <Dimension name="time" default="2026-12-15T12:30:00Z" ...>
    private val DEFAULT_TIME = Regex("""<Dimension[^>]*name="time"[^>]*default="([^"]+)"""")

    fun frameFromCapabilities(xml: String): String? = DEFAULT_TIME.find(xml)?.groupValues?.get(1)

    // The tile template for one frame of one layer. The explicit time is what keeps every tile on
    // screen from the same frame: without it the server mixes frames and the picture has seams.
    fun tileUrl(layer: String, frame: String): String =
        "$HOST/wms?service=WMS&request=GetMap&version=1.3.0&layers=$layer&styles=" +
            "&format=image/png&transparent=true&crs=EPSG:3857&width=256&height=256" +
            "&bbox={bbox-epsg-3857}&time=$frame"
}
