package io.github.menadion.magus

import android.content.Context
import android.location.Location
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

// One recorded position along a member's trail. offAfter: sharing went off after this point, so nothing
// was recorded between it and the next one.
data class TrailPoint(
    val lat: Double,
    val lng: Double,
    val timeMillis: Long,
    val offAfter: Boolean = false,
)

// One stretch of a trail to draw. recorded = false is a stretch Mogar did not see: its two ends are
// real, the line between them is not a route anyone took, so it is drawn broken.
data class TrailRun(val points: List<TrailPoint>, val recorded: Boolean)

// Pure logic for Mogar's 8-hour GPS breadcrumb trail (M's rulings, 2026-12-19 & 2026-12-23):
//   - Records GPS fixes while sharing is on, filtering blurry fixes (<= 25 m accuracy, move >= max(30 m, 1.5 * accuracy)),
//     impossible-speed teleports (> 55 m/s within a segment), and single-point boomerang spikes.
//   - Keeps a rolling 8-hour window, capped at 240 points by dropping the most-collinear interior
//     points first (preserving corners and never creating a fake > 30-minute gap on straight roads).
//   - Never leaves a hole: a stretch it did not record is a run of its own, drawn broken (M's rulings,
//     2026-12-24). That is any stretch where sharing went off, by a tap or because the phone's
//     location did, and any gap over 30 minutes that ends more than 300 m away (dead battery, no
//     signal). A gap over 30 minutes that ends close by was a stop, so it is joined solid.
//   - Softens small draw-time wobbles (bevel capped at 15 m so intersections stay on the road)
//     and computes minute-based fade stops (faint older tail -> solid bright live dot).
//   - Encodes into a compact delta string ("v1:latE5,lngE5,tSec;dLat,dLng,dT;...") that rides on
//     the member's existing Firestore record (~2-4 KB at cap, zero extra writes, no rules change).
//     The off marks ride in a field of their own: a fourth value per point would make every phone on
//     0.20.x or older read the whole trail as empty.
object Trail {
    const val WINDOW_MS = 8L * 60 * 60 * 1000
    const val MAX_POINTS = 240
    const val MIN_MOVE_METERS = 30.0
    const val MAX_ACCURACY_METERS = 25.0
    const val ACCURACY_MOVE_MULTIPLIER = 1.5
    const val MAX_SPEED_MPS = 55.0 // ~198 km/h; rejects instant GPS/cell teleports within a segment
    const val SPIKE_MIN_LEG_METERS = 50.0
    const val SPIKE_DETOUR_RATIO = 3.0 // out + back >= 3x direct distance = razor-sharp needle spike
    const val SPIKE_WINDOW_MS = 3L * 60 * 1000 // never touch slow real out-and-back errands
    const val SPIKE_SPEED_RATIO = 2.0 // both legs over 2x the speed just around them, or it is a real trip
    const val SEGMENT_GAP_MS = 30L * 60 * 1000

    // How far from a long stop the next point can be and still count as leaving it. Points are 15 s
    // apart and blurry ones are skipped, so driving off can put the first good one a few hundred metres on.
    const val STOP_RADIUS_METERS = 300.0
    const val CONNECT_DOT_MIN_METERS = 5.0
    const val MAX_SMOOTH_OFFSET_METERS = 15.0
    const val FADE_MIN_SPAN_MINUTES = 5.0
    const val FADE_MAX_SPAN_MINUTES = 60.0
    const val FADE_MIN_ALPHA = 0.22
    const val FADE_MAX_ALPHA = 0.95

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

    // Approximate perpendicular distance (in metres) from point p to the straight segment a -> b.
    private fun perpendicularDistanceMeters(p: TrailPoint, a: TrailPoint, b: TrailPoint): Double {
        val cosLat = cos(Math.toRadians((a.lat + b.lat) * 0.5))
        val metersPerDegLat = 111_320.0
        val metersPerDegLng = 111_320.0 * cosLat
        val ax = 0.0
        val ay = 0.0
        val bx = (b.lng - a.lng) * metersPerDegLng
        val by = (b.lat - a.lat) * metersPerDegLat
        val px = (p.lng - a.lng) * metersPerDegLng
        val py = (p.lat - a.lat) * metersPerDegLat
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-6) return sqrt(px * px + py * py)
        val t = ((px * dx + py * dy) / lenSq).coerceIn(0.0, 1.0)
        val projX = t * dx
        val projY = t * dy
        return sqrt((px - projX) * (px - projX) + (py - projY) * (py - projY))
    }

    // Drops points outside the rolling 8-hour window relative to nowMillis.
    fun prune(points: List<TrailPoint>, nowMillis: Long): List<TrailPoint> {
        val cutoff = nowMillis - WINDOW_MS
        return points.filter { it.timeMillis >= cutoff }
    }

    // Strips single-point "needle" spikes (and alternating left-right zigzags) where a point shoots
    // >= 50 m off-path and the very next fix snaps back within 3 minutes. Turning round at the end of
    // a street has that same shape, so both legs must also be far faster than the movement around
    // them. Leaves real corners and out-and-back trips untouched.
    fun removeSpikes(points: List<TrailPoint>): List<TrailPoint> {
        if (points.size < 3) return points
        val out = points.toMutableList()
        var changed = true
        while (changed && out.size >= 3) {
            changed = false
            var i = 1
            while (i < out.size - 1) {
                val a = out[i - 1]
                val b = out[i]
                val c = out[i + 1]
                val withinSegment =
                    !a.offAfter && !b.offAfter &&
                        (b.timeMillis - a.timeMillis <= SEGMENT_GAP_MS) &&
                        (c.timeMillis - b.timeMillis <= SEGMENT_GAP_MS) &&
                        (c.timeMillis - a.timeMillis <= SPIKE_WINDOW_MS)
                if (withinSegment) {
                    val dAB = distanceMeters(a.lat, a.lng, b.lat, b.lng)
                    val dBC = distanceMeters(b.lat, b.lng, c.lat, c.lng)
                    val dAC = distanceMeters(a.lat, a.lng, c.lat, c.lng)
                    if (dAB >= SPIKE_MIN_LEG_METERS &&
                        dBC >= SPIKE_MIN_LEG_METERS &&
                        (dAB + dBC) >= SPIKE_DETOUR_RATIO * maxOf(dAC, 1.0) &&
                        outrunsItsSurroundings(out, i)
                    ) {
                        out.removeAt(i)
                        changed = true
                        continue
                    }
                }
                i++
            }
        }
        return out
    }

    // Whether the legs in and out of point i are both faster than SPIKE_SPEED_RATIO times the fastest
    // of the two legs before them and the two after. With no legs around to compare against, it cannot
    // tell yet and says no: the next fixes bring them, and removeSpikes looks again on each one.
    private fun outrunsItsSurroundings(points: List<TrailPoint>, i: Int): Boolean {
        val around = listOf(i - 3, i - 2, i + 1, i + 2)
            .filter { it >= 0 && it + 1 < points.size }
            .maxOfOrNull { legSpeed(points[it], points[it + 1]) } ?: return false
        return minOf(legSpeed(points[i - 1], points[i]), legSpeed(points[i], points[i + 1])) > SPIKE_SPEED_RATIO * around
    }

    // Metres per second from one point to the next.
    private fun legSpeed(from: TrailPoint, to: TrailPoint): Double =
        distanceMeters(from.lat, from.lng, to.lat, to.lng) / maxOf((to.timeMillis - from.timeMillis) / 1000.0, 1.0)

    // Appends a fix if it is valid, accurate enough, in order, far enough from the last point, and
    // physically reachable. Strips any single-point spike exposed by the new fix, then trims to cap.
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
            val dist = distanceMeters(last.lat, last.lng, lat, lng)
            val minMove = if (accuracyMeters != null) {
                maxOf(MIN_MOVE_METERS, accuracyMeters.toDouble() * ACCURACY_MOVE_MULTIPLIER)
            } else {
                MIN_MOVE_METERS
            }
            if (dist < minMove) {
                // Sharing went off and came back on in the same spot: nothing was missed after all.
                return if (last.offAfter && timeMillis > last.timeMillis) {
                    pruned.dropLast(1) + last.copy(offAfter = false)
                } else {
                    pruned
                }
            }
            val dtMs = timeMillis - last.timeMillis
            if (dtMs <= SEGMENT_GAP_MS) {
                val dtSec = maxOf(dtMs / 1000.0, 1.0)
                if (dist / dtSec > MAX_SPEED_MPS) return pruned
            }
        }

        val cleaned = removeSpikes(pruned + TrailPoint(lat, lng, timeMillis))
        return if (cleaned.size > MAX_POINTS) thin(cleaned, MAX_POINTS) else cleaned
    }

    // Reduces a list past maxPoints by removing the most-collinear interior point first (so corners
    // stay sharp and straight roads collapse), while never merging across a > 30-minute gap and
    // never dropping a point if doing so would create a fake > 30-minute gap on a straight road.
    fun thin(points: List<TrailPoint>, maxPoints: Int = MAX_POINTS): List<TrailPoint> {
        if (points.size <= maxPoints) return points
        val out = points.toMutableList()
        while (out.size > maxPoints) {
            var bestIdx = -1
            var bestErr = Double.POSITIVE_INFINITY
            for (i in 1 until out.size - 1) {
                val prev = out[i - 1]
                val curr = out[i]
                val next = out[i + 1]
                // Never drop either end of a stretch sharing was off for: that would move the broken line.
                if (prev.offAfter || curr.offAfter) continue
                // Never drop a segment endpoint or bridge a gap past SEGMENT_GAP_MS.
                if (curr.timeMillis - prev.timeMillis > SEGMENT_GAP_MS) continue
                if (next.timeMillis - curr.timeMillis > SEGMENT_GAP_MS) continue
                if (next.timeMillis - prev.timeMillis > SEGMENT_GAP_MS) continue
                val err = perpendicularDistanceMeters(curr, prev, next)
                if (err < bestErr) {
                    bestErr = err
                    bestIdx = i
                }
            }
            if (bestIdx == -1) {
                // Fallback if every remaining point sits right on a 30-minute spacing boundary:
                // drop the oldest interior point that won't break the start or end.
                if (out[1].offAfter) out[0] = out[0].copy(offAfter = true)
                out.removeAt(1)
            } else {
                out.removeAt(bestIdx)
            }
        }
        return out
    }

    // Splits a member's trail into the runs to draw, within the 8-hour window. Strips any single-point
    // spikes first and, if liveLat/liveLng is supplied, carries the trail on to the live dot. Each run
    // starts where the one before it ended, so the trail reads as one line, solid or broken.
    fun runs(
        points: List<TrailPoint>,
        nowMillis: Long,
        liveLat: Double? = null,
        liveLng: Double? = null,
        liveTimeMillis: Long? = null,
    ): List<TrailRun> {
        val fresh = removeSpikes(prune(points, nowMillis))
        if (fresh.isEmpty()) return emptyList()

        val withLive = if (
            liveLat != null && liveLng != null &&
            liveLat.isFinite() && liveLng.isFinite() &&
            liveLat in -90.0..90.0 && liveLng in -180.0..180.0
        ) {
            val last = fresh.last()
            val liveT = liveTimeMillis ?: nowMillis
            val movedEnough = distanceMeters(last.lat, last.lng, liveLat, liveLng) >= CONNECT_DOT_MIN_METERS
            if (liveT >= last.timeMillis && movedEnough) fresh + TrailPoint(liveLat, liveLng, liveT) else fresh
        } else {
            fresh
        }

        val result = mutableListOf<TrailRun>()
        var current = mutableListOf(withLive.first())
        fun closeCurrent() {
            if (current.size >= 2) result.add(TrailRun(current, recorded = true))
        }
        for (i in 1 until withLive.size) {
            val prev = withLive[i - 1]
            val pt = withLive[i]
            val longGap = pt.timeMillis - prev.timeMillis > SEGMENT_GAP_MS
            when {
                prev.offAfter || (longGap && distanceMeters(prev.lat, prev.lng, pt.lat, pt.lng) > STOP_RADIUS_METERS) -> {
                    closeCurrent()
                    result.add(TrailRun(listOf(prev, pt), recorded = false))
                    current = mutableListOf(pt)
                }
                longGap -> {
                    // A stop. The next run starts on the same spot, timed at the leaving and not the
                    // arriving, so the trip after it fades by its own minutes.
                    closeCurrent()
                    current = mutableListOf(prev.copy(timeMillis = pt.timeMillis), pt)
                }
                else -> current.add(pt)
            }
        }
        closeCurrent()
        return result
    }

    // Notes that sharing went off here, so whatever comes after the newest point was not recorded.
    fun markOff(points: List<TrailPoint>): List<TrailPoint> {
        val last = points.lastOrNull() ?: return points
        return if (last.offAfter) points else points.dropLast(1) + last.copy(offAfter = true)
    }

    // Draw-time smoothing (M's pick H, 2026-12-23): gently rounds sharp micro-wiggles using a
    // capped corner bevel (<= 15 m from each vertex) while keeping start/end pinned and keeping
    // long road legs on the street. Never mutates stored trail data.
    fun smooth(segment: List<TrailPoint>): List<TrailPoint> {
        if (segment.size < 3) return segment
        val out = ArrayList<TrailPoint>(segment.size * 2)
        out.add(segment.first())
        for (i in 1 until segment.size - 1) {
            val prev = segment[i - 1]
            val curr = segment[i]
            val next = segment[i + 1]
            val dIn = distanceMeters(prev.lat, prev.lng, curr.lat, curr.lng)
            val dOut = distanceMeters(curr.lat, curr.lng, next.lat, next.lng)
            if (dIn < 1.0 || dOut < 1.0) {
                out.add(curr)
                continue
            }
            val fracIn = minOf(0.25, MAX_SMOOTH_OFFSET_METERS / dIn)
            val fracOut = minOf(0.25, MAX_SMOOTH_OFFSET_METERS / dOut)
            val before = TrailPoint(
                lat = curr.lat + (prev.lat - curr.lat) * fracIn,
                lng = curr.lng + (prev.lng - curr.lng) * fracIn,
                timeMillis = curr.timeMillis + ((prev.timeMillis - curr.timeMillis) * fracIn).roundToLong(),
            )
            val after = TrailPoint(
                lat = curr.lat + (next.lat - curr.lat) * fracOut,
                lng = curr.lng + (next.lng - curr.lng) * fracOut,
                timeMillis = curr.timeMillis + ((next.timeMillis - curr.timeMillis) * fracOut).roundToLong(),
            )
            out.add(before)
            out.add(after)
        }
        out.add(segment.last())
        return out
    }

    // Where the fade starts counting: the start of the current trip, meaning everything since the last
    // gap over 30 minutes. A short stretch with sharing off does not start a new trip, so the line
    // keeps fading evenly across it.
    fun tripStart(runs: List<TrailRun>): Long {
        var start = runs.last().points.last().timeMillis
        for (i in runs.indices.reversed()) {
            val first = runs[i].points.first().timeMillis
            val last = runs[i].points.last().timeMillis
            if (!runs[i].recorded && last - first > SEGMENT_GAP_MS) return start
            start = first
            if (i > 0 && first - runs[i - 1].points.last().timeMillis > SEGMENT_GAP_MS) return start
        }
        return start
    }

    private fun fadeSpanMinutes(fromMillis: Long, endMillis: Long): Double =
        maxOf(0.0, (endMillis - fromMillis) / 60_000.0).coerceIn(FADE_MIN_SPAN_MINUTES, FADE_MAX_SPAN_MINUTES)

    private fun fadeAlpha(timeMillis: Long, endMillis: Long, spanMinutes: Double): Double {
        val ageMin = maxOf(0.0, (endMillis - timeMillis) / 60_000.0)
        val recency = (1.0 - (ageMin / spanMinutes)).coerceIn(0.0, 1.0)
        return FADE_MIN_ALPHA + (FADE_MAX_ALPHA - FADE_MIN_ALPHA) * recency
    }

    // One even strength for a whole run, by the age of its middle. Only the newest solid run gets the
    // moving fade below, because the map can fade just one line at a time.
    fun runAlpha(run: TrailRun, nowMillis: Long, fadeFromMillis: Long): Double {
        val middle = (run.points.first().timeMillis + run.points.last().timeMillis) / 2
        return fadeAlpha(middle, nowMillis, fadeSpanMinutes(fadeFromMillis, nowMillis))
    }

    // Minute-based fade stops along a drawn segment (M's pick F, 2026-12-23: "live dot by minutes
    // not hours"). Returns strictly increasing (lineProgress, alpha) pairs for MapLibre's
    // lineGradient, fading over the trip's recent minutes (clamped to 5..60 min) so both a
    // short 15-minute trip and a multi-hour trip ramp visibly from faint tail to bright live dot.
    fun fadeStops(
        segment: List<TrailPoint>,
        nowMillis: Long,
        fadeFromMillis: Long? = null,
    ): List<Pair<Double, Double>> {
        val fractions = listOf(0.0, 0.2, 0.4, 0.6, 0.8, 1.0)
        if (segment.size < 2) {
            return fractions.map { it to FADE_MAX_ALPHA }
        }
        val cumDist = DoubleArray(segment.size)
        for (i in 1 until segment.size) {
            cumDist[i] = cumDist[i - 1] + distanceMeters(
                segment[i - 1].lat, segment[i - 1].lng,
                segment[i].lat, segment[i].lng,
            )
        }
        val totalDist = cumDist.last()
        val endTime = maxOf(nowMillis, segment.last().timeMillis)
        val fadeSpanMin = fadeSpanMinutes(fadeFromMillis ?: segment.first().timeMillis, endTime)

        return fractions.map { frac ->
            val tAtFrac = if (totalDist <= 1e-3) {
                segment.first().timeMillis + ((segment.last().timeMillis - segment.first().timeMillis) * frac).roundToLong()
            } else {
                val target = totalDist * frac
                var idx = 1
                while (idx < cumDist.size - 1 && cumDist[idx] < target) idx++
                val segLen = cumDist[idx] - cumDist[idx - 1]
                val local = if (segLen <= 1e-6) 0.0 else ((target - cumDist[idx - 1]) / segLen).coerceIn(0.0, 1.0)
                segment[idx - 1].timeMillis + ((segment[idx].timeMillis - segment[idx - 1].timeMillis) * local).roundToLong()
            }
            frac to fadeAlpha(tAtFrac, endTime, fadeSpanMin)
        }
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

    // The off marks, as the times of the points they sit on: "v1:tSec,tSec". Null when there are none,
    // so Firestore can drop the field cleanly.
    fun encodeOffs(points: List<TrailPoint>): String? =
        points.filter { it.offAfter }
            .ifEmpty { return null }
            .joinToString(",", prefix = PREFIX) { (it.timeMillis / 1000L).toString() }

    private fun decodeOffs(raw: String?): Set<Long> {
        if (raw == null || !raw.startsWith(PREFIX)) return emptySet()
        return raw.substring(PREFIX.length).split(',').mapNotNull { it.toLongOrNull() }.toSet()
    }

    // Decodes a compact delta string and puts the off marks back on their points. Unknown versions or
    // malformed input return emptyList(); marks that cannot be read are left out and never cost the trail.
    fun decode(raw: String?, rawOffs: String? = null): List<TrailPoint> {
        if (raw.isNullOrBlank() || !raw.startsWith(PREFIX)) return emptyList()
        val body = raw.substring(PREFIX.length)
        if (body.isEmpty()) return emptyList()
        val parts = body.split(';')
        val out = ArrayList<TrailPoint>(parts.size)
        val offs = decodeOffs(rawOffs)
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
            out.add(TrailPoint(lat, lng, tSec * 1000L, offAfter = tSec in offs))
        }
        return out
    }
}

// On-device persistence for this phone's own 8-hour trail. Survives offline stretches (such as at
// sea) and process restarts; cleared on Leave so an old family's trail never leaks to a new one.
object TrailStore {
    private const val KEY = "trail_v1"
    private const val KEY_OFFS = "trail_offs_v1"

    @Volatile
    private var cache: List<TrailPoint>? = null

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    @Synchronized
    private fun loadLocked(context: Context): List<TrailPoint> {
        cache?.let { return it }
        val loaded = Trail.decode(prefs(context).getString(KEY, null), prefs(context).getString(KEY_OFFS, null))
        cache = loaded
        return loaded
    }

    @Synchronized
    private fun saveLocked(context: Context, points: List<TrailPoint>) {
        cache = points
        val encoded = Trail.encode(points)
        val offs = Trail.encodeOffs(points)
        prefs(context).edit().apply {
            if (encoded == null) remove(KEY) else putString(KEY, encoded)
            if (offs == null) remove(KEY_OFFS) else putString(KEY_OFFS, offs)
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

    // Called on every switch-off, whoever did it (see Family.writeSharing).
    @Synchronized
    fun markOff(context: Context) {
        val loaded = loadLocked(context)
        val marked = Trail.markOff(loaded)
        if (marked != loaded) saveLocked(context, marked)
    }

    @Synchronized
    fun clear(context: Context) {
        cache = emptyList()
        prefs(context).edit().remove(KEY).remove(KEY_OFFS).apply()
    }
}
