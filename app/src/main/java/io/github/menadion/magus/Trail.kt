package io.github.menadion.magus

import android.content.Context
import android.location.Location
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

// One recorded position along a member's trail.
data class TrailPoint(
    val lat: Double,
    val lng: Double,
    val timeMillis: Long,
)

// Pure logic for Mogar's 8-hour GPS breadcrumb trail (M's rulings, 2026-12-19):
//   - Records GPS fixes while sharing is on, filtering indoor drift (<= 50 m accuracy, >= 30 m move).
//   - Keeps a rolling 8-hour window, capped at 240 points by thinning the older half so long trips
//     (e.g. an 8-hour commute or sea voyage) stay complete end-to-end instead of losing their start.
//   - Splits into separate line segments across gaps longer than 30 minutes (e.g. sharing paused
//     and resumed elsewhere) so no straight line jumps across town.
//   - Encodes into a compact delta string ("v1:latE5,lngE5,tSec;dLat,dLng,dT;...") that rides on
//     the member's existing Firestore record (~2-4 KB at cap, zero extra writes, no rules change).
object Trail {
    const val WINDOW_MS = 8L * 60 * 60 * 1000
    const val MAX_POINTS = 240
    const val MIN_MOVE_METERS = 30.0
    const val MAX_ACCURACY_METERS = 50.0
    const val SEGMENT_GAP_MS = 30L * 60 * 1000
    const val CONNECT_DOT_MIN_METERS = 5.0

    private const val PREFIX = "v1:"
    private const val EARTH_RADIUS_M = 6_371_000.0

    // Great-circle distance between two coordinates in metres (JVM-safe for unit tests).
    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2) * sin(dLng / 2)
        return 2 * EARTH_RADIUS_M * atan2(sqrt(a), sqrt(1 - a))
    }

    // Drops points outside the rolling 8-hour window relative to nowMillis.
    fun prune(points: List<TrailPoint>, nowMillis: Long): List<TrailPoint> {
        val cutoff = nowMillis - WINDOW_MS
        return points.filter { it.timeMillis >= cutoff }
    }

    // Appends a fix if it is valid, accurate enough, in order, and far enough from the last point.
    // Returns the updated (pruned and thinned) list.
    fun append(
        existing: List<TrailPoint>,
        lat: Double,
        lng: Double,
        timeMillis: Long,
        accuracyMeters: Float? = null,
        nowMillis: Long = timeMillis,
    ): List<TrailPoint> {
        val pruned = prune(existing, nowMillis)
        if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) return pruned
        if (accuracyMeters != null && (!accuracyMeters.isFinite() || accuracyMeters > MAX_ACCURACY_METERS)) return pruned
        if (timeMillis < nowMillis - WINDOW_MS) return pruned

        val last = pruned.lastOrNull()
        if (last != null) {
            if (timeMillis < last.timeMillis) return pruned
            if (distanceMeters(last.lat, last.lng, lat, lng) < MIN_MOVE_METERS) return pruned
        }

        val next = pruned + TrailPoint(lat, lng, timeMillis)
        return if (next.size > MAX_POINTS) thin(next, MAX_POINTS) else next
    }

    // Reduces a list past maxPoints by dropping every second interior point in the older half,
    // keeping the earliest point (so the 8-hour start survives) and the entire newer half intact.
    fun thin(points: List<TrailPoint>, maxPoints: Int = MAX_POINTS): List<TrailPoint> {
        var current = points
        while (current.size > maxPoints) {
            val split = current.size / 2
            val thinned = ArrayList<TrailPoint>(current.size - split / 2)
            for (i in 0 until split) {
                if (i == 0 || i % 2 == 0) thinned.add(current[i])
            }
            for (i in split until current.size) {
                thinned.add(current[i])
            }
            if (thinned.size >= current.size) return current.takeLast(maxPoints)
            current = thinned
        }
        return current
    }

    // Splits a member's trail into drawable line segments (each >= 2 points) within the 8-hour
    // window. If liveLat/liveLng is supplied (the member's current dot) and recent relative to the
    // last trail point, extends the final segment to meet the dot so the line doesn't stop short.
    fun segments(
        points: List<TrailPoint>,
        nowMillis: Long,
        liveLat: Double? = null,
        liveLng: Double? = null,
        liveTimeMillis: Long? = null,
    ): List<List<TrailPoint>> {
        val fresh = prune(points, nowMillis)
        if (fresh.isEmpty()) return emptyList()

        val withLive = if (
            liveLat != null && liveLng != null &&
            liveLat.isFinite() && liveLng.isFinite() &&
            liveLat in -90.0..90.0 && liveLng in -180.0..180.0
        ) {
            val last = fresh.last()
            val liveT = liveTimeMillis ?: nowMillis
            val gapOk = liveT >= last.timeMillis && liveT - last.timeMillis <= SEGMENT_GAP_MS
            val movedEnough = distanceMeters(last.lat, last.lng, liveLat, liveLng) >= CONNECT_DOT_MIN_METERS
            if (gapOk && movedEnough) fresh + TrailPoint(liveLat, liveLng, liveT) else fresh
        } else {
            fresh
        }

        val result = mutableListOf<MutableList<TrailPoint>>()
        var current = mutableListOf(withLive.first())
        for (i in 1 until withLive.size) {
            val prev = withLive[i - 1]
            val pt = withLive[i]
            if (pt.timeMillis - prev.timeMillis > SEGMENT_GAP_MS) {
                if (current.size >= 2) result.add(current)
                current = mutableListOf(pt)
            } else {
                current.add(pt)
            }
        }
        if (current.size >= 2) result.add(current)
        return result
    }

    // Encodes points into a compact delta string ("v1:latE5,lngE5,tSec;dLat,dLng,dT;...").
    // Returns null for an empty list so Firestore can drop the field cleanly.
    fun encode(points: List<TrailPoint>): String? {
        if (points.isEmpty()) return null
        val sb = StringBuilder(PREFIX.length + points.size * 14)
        sb.append(PREFIX)
        var prevLat = 0L
        var prevLng = 0L
        var prevSec = 0L
        points.forEachIndexed { index, pt ->
            val latE5 = (pt.lat * 1e5).roundToLong()
            val lngE5 = (pt.lng * 1e5).roundToLong()
            val tSec = pt.timeMillis / 1000L
            if (index > 0) sb.append(';')
            if (index == 0) {
                sb.append(latE5).append(',').append(lngE5).append(',').append(tSec)
            } else {
                sb.append(latE5 - prevLat).append(',').append(lngE5 - prevLng).append(',').append(tSec - prevSec)
            }
            prevLat = latE5
            prevLng = lngE5
            prevSec = tSec
        }
        return sb.toString()
    }

    // Decodes a compact delta string. Unknown versions or malformed input return emptyList().
    fun decode(raw: String?): List<TrailPoint> {
        if (raw.isNullOrBlank() || !raw.startsWith(PREFIX)) return emptyList()
        val body = raw.substring(PREFIX.length)
        if (body.isEmpty()) return emptyList()
        val parts = body.split(';')
        val out = ArrayList<TrailPoint>(parts.size)
        var latE5 = 0L
        var lngE5 = 0L
        var tSec = 0L
        for (i in parts.indices) {
            val fields = parts[i].split(',')
            if (fields.size != 3) return emptyList()
            val a = fields[0].toLongOrNull() ?: return emptyList()
            val b = fields[1].toLongOrNull() ?: return emptyList()
            val c = fields[2].toLongOrNull() ?: return emptyList()
            if (i == 0) {
                latE5 = a
                lngE5 = b
                tSec = c
            } else {
                latE5 += a
                lngE5 += b
                tSec += c
            }
            val lat = latE5 / 1e5
            val lng = lngE5 / 1e5
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return emptyList()
            out.add(TrailPoint(lat, lng, tSec * 1000L))
        }
        return out
    }
}

// On-device persistence for this phone's own 8-hour trail. Survives offline stretches (such as at
// sea) and process restarts; cleared on Leave so an old family's trail never leaks to a new one.
object TrailStore {
    private const val KEY = "trail_v1"

    @Volatile
    private var cache: List<TrailPoint>? = null

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    @Synchronized
    private fun loadLocked(context: Context): List<TrailPoint> {
        cache?.let { return it }
        val loaded = Trail.decode(prefs(context).getString(KEY, null))
        cache = loaded
        return loaded
    }

    @Synchronized
    private fun saveLocked(context: Context, points: List<TrailPoint>) {
        cache = points
        val encoded = Trail.encode(points)
        prefs(context).edit().apply {
            if (encoded == null) remove(KEY) else putString(KEY, encoded)
        }.apply()
    }

    @Synchronized
    fun record(context: Context, location: Location, nowMillis: Long = System.currentTimeMillis()): List<TrailPoint> {
        val current = loadLocked(context)
        val fixTime = location.time.takeIf { it > 0L && it <= nowMillis + 60_000L } ?: nowMillis
        val accuracy = if (location.hasAccuracy()) location.accuracy else null
        val updated = Trail.append(current, location.latitude, location.longitude, fixTime, accuracy, nowMillis)
        if (updated != current) saveLocked(context, updated)
        return updated
    }

    @Synchronized
    fun current(context: Context, nowMillis: Long = System.currentTimeMillis()): List<TrailPoint> {
        val loaded = loadLocked(context)
        val pruned = Trail.prune(loaded, nowMillis)
        if (pruned.size != loaded.size) saveLocked(context, pruned)
        return pruned
    }

    @Synchronized
    fun encoded(context: Context, nowMillis: Long = System.currentTimeMillis()): String? =
        Trail.encode(current(context, nowMillis))

    @Synchronized
    fun clear(context: Context) {
        cache = emptyList()
        prefs(context).edit().remove(KEY).apply()
    }
}
