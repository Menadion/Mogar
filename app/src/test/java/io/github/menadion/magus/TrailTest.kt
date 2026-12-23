package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Pins Trail's 8-hour window, accuracy/drift filtering, teleport and spike stripping,
// corner-preserving thinning, draw-time smoothing, minute fade stops, gap splitting, and compact
// delta wire format (M's rulings, 2026-12-19 & 2026-12-23).
class TrailTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val baseTime = 1_800_000_000_000L

    // ~111 m per 0.001 degree of latitude.
    private val lat0 = 14.5995
    private val lng0 = 120.9842

    @Test fun rejectsCoarseAccuracyAndIndoorDrift() {
        var pts = emptyList<TrailPoint>()
        // Blurry (> 25 m) rejected.
        pts = Trail.append(pts, lat0, lng0, baseTime, accuracyMeters = 35f)
        assertEquals(0, pts.size)

        // First good fix accepted (<= 25 m).
        pts = Trail.append(pts, lat0, lng0, baseTime + 10_000L, accuracyMeters = 12f)
        assertEquals(1, pts.size)

        // ~11 m move (< 30 m) rejected as stationary drift.
        pts = Trail.append(pts, lat0 + 0.0001, lng0, baseTime + 40_000L, accuracyMeters = 8f)
        assertEquals(1, pts.size)

        // ~33 m move with 24 m accuracy (< 1.5 * 24 = 36 m) rejected as accuracy-bounded drift.
        pts = Trail.append(pts, lat0 + 0.0003, lng0, baseTime + 55_000L, accuracyMeters = 24f)
        assertEquals(1, pts.size)

        // ~55 m move (>= max(30, 1.5 * 10)) accepted.
        pts = Trail.append(pts, lat0 + 0.0005, lng0, baseTime + 70_000L, accuracyMeters = 10f)
        assertEquals(2, pts.size)
    }

    @Test fun rejectsImpossibleSpeedTeleportsWithinSegmentButAllowsAfterGap() {
        var pts = Trail.append(emptyList(), lat0, lng0, baseTime, accuracyMeters = 8f)
        // 1.1 km jump in 5 seconds (~222 m/s > 55 m/s) rejected as teleport.
        pts = Trail.append(pts, lat0 + 0.01, lng0, baseTime + 5_000L, accuracyMeters = 8f)
        assertEquals(1, pts.size)

        // Normal driving: 220 m in 15 seconds (~14.7 m/s) accepted.
        pts = Trail.append(pts, lat0 + 0.002, lng0, baseTime + 15_000L, accuracyMeters = 8f)
        assertEquals(2, pts.size)

        // After a > 30-minute gap, a distant location starts a fresh segment cleanly.
        pts = Trail.append(pts, lat0 + 1.0, lng0, baseTime + 45 * min, accuracyMeters = 8f)
        assertEquals(3, pts.size)
    }

    @Test fun stripsSinglePointNeedlesAndAlternatingZigzagsWithoutDroppingCorners() {
        // Southward travel with a single giant northward needle spike (like Mindanao Tire).
        var pts = emptyList<TrailPoint>()
        pts = Trail.append(pts, lat0, lng0, baseTime, 8f)
        pts = Trail.append(pts, lat0 - 0.0010, lng0, baseTime + 15_000L, 8f)
        // Spike shoots ~250 m north in 15 s (16.7 m/s passes speed check, caught once next fix snaps back).
        pts = Trail.append(pts, lat0 + 0.0012, lng0, baseTime + 30_000L, 8f)
        pts = Trail.append(pts, lat0 - 0.0018, lng0, baseTime + 45_000L, 8f)
        assertEquals(3, pts.size)
        assertTrue("northward spike dropped", pts.none { it.lat > lat0 + 0.0005 })

        // Real 90-degree street corner is preserved.
        val corner = listOf(
            TrailPoint(lat0, lng0, baseTime),
            TrailPoint(lat0 + 0.001, lng0, baseTime + 15_000L),
            TrailPoint(lat0 + 0.001, lng0 + 0.001, baseTime + 30_000L),
        )
        assertEquals(corner, Trail.removeSpikes(corner))

        // Slow 5-minute out-and-back errand (> 3 min window) is preserved.
        val errand = listOf(
            TrailPoint(lat0, lng0, baseTime),
            TrailPoint(lat0 + 0.002, lng0, baseTime + 3 * min),
            TrailPoint(lat0 + 0.0001, lng0, baseTime + 6 * min),
        )
        assertEquals(errand, Trail.removeSpikes(errand))
    }

    // Metres east and north of the start point, as a position 15 seconds after the one before it.
    // Fed through append one by one, as the phone does.
    private fun drive(vararg metres: Pair<Int, Int>, stopAfter: Int = -1, stopMillis: Long = 0L): List<TrailPoint> {
        var pts = emptyList<TrailPoint>()
        var time = baseTime
        metres.forEachIndexed { i, (east, north) ->
            pts = Trail.append(pts, lat0 + north / 111_195.0, lng0 + east / 107_600.0, time, 8f)
            time += 15_000L
            if (i == stopAfter) time += stopMillis
        }
        return pts
    }

    @Test fun keepsAQuickDriveDownASideStreetAndBack() {
        // 100 m per fix (24 km/h): up a 300 m side street, straight back, and on down the road.
        val straightBack = drive(
            -200 to 0, -100 to 0, 0 to 0,
            0 to 100, 0 to 200, 0 to 300, 0 to 200, 0 to 100,
            0 to 0, 100 to 0, 200 to 0,
        )
        assertEquals(11, straightBack.size)

        // 120 m per fix (29 km/h) with a one-minute stop at the far end, dropping someone off.
        val dropOff = drive(
            -240 to 0, -120 to 0, 0 to 0,
            0 to 120, 0 to 240, 0 to 360, 0 to 240, 0 to 120,
            0 to 0, 120 to 0, 240 to 0,
            stopAfter = 5, stopMillis = min,
        )
        assertEquals(11, dropOff.size)
    }

    @Test fun stillStripsAJumpFarFasterThanTheDrivingAroundIt() {
        // 80 m per fix along a road, one fix thrown 350 m sideways.
        val sideways = drive(0 to 0, 80 to 0, 160 to 0, 240 to 350, 320 to 0, 400 to 0)
        assertEquals(5, sideways.size)

        // Every other fix thrown sideways: each is dropped as the next good one arrives.
        val zigzag = drive(0 to 0, 80 to 0, 160 to 350, 240 to 0, 320 to 350, 400 to 0, 480 to 350, 560 to 0)
        assertEquals(5, zigzag.size)
    }

    @Test fun rejectsInvalidAndOutOfOrderFixes() {
        var pts = Trail.append(emptyList(), Double.NaN, lng0, baseTime, 10f)
        assertEquals(0, pts.size)
        pts = Trail.append(pts, 95.0, lng0, baseTime, 10f)
        assertEquals(0, pts.size)

        pts = Trail.append(pts, lat0, lng0, baseTime + 60_000L, 10f)
        // Earlier timestamp than last recorded fix is ignored even if far away.
        pts = Trail.append(pts, lat0 + 0.01, lng0, baseTime, 10f)
        assertEquals(1, pts.size)
    }

    @Test fun prunesAtEightHourBoundary() {
        val exactEdge = TrailPoint(lat0, lng0, baseTime - Trail.WINDOW_MS)
        val tooOld = TrailPoint(lat0 + 0.001, lng0, baseTime - Trail.WINDOW_MS - 1)
        val recent = TrailPoint(lat0 + 0.002, lng0, baseTime - 5 * min)
        val pruned = Trail.prune(listOf(tooOld, exactEdge, recent), nowMillis = baseTime)
        assertEquals(listOf(exactEdge, recent), pruned)
    }

    @Test fun thinsStraightSectionsFirstWhilePreservingCornersAndGapContinuity() {
        // Simulate 8 hours at 15-second steps with a sharp 90-degree turn right in the middle.
        var pts = emptyList<TrailPoint>()
        val start = baseTime
        val total = 480 // 2 hours at 15 s -> exceeds 240 cap
        val turnAt = total / 2
        var cornerPoint: TrailPoint? = null
        for (i in 0 until total) {
            val t = start + i * 15_000L
            val lat = if (i <= turnAt) lat0 + i * 0.0005 else lat0 + turnAt * 0.0005
            val lng = if (i <= turnAt) lng0 else lng0 + (i - turnAt) * 0.0005
            if (i == turnAt) cornerPoint = TrailPoint(lat, lng, t)
            pts = Trail.append(pts, lat, lng, t, accuracyMeters = 8f, nowMillis = t)
        }
        assertEquals(Trail.MAX_POINTS, pts.size)
        assertEquals(start, pts.first().timeMillis)
        assertEquals(start + (total - 1) * 15_000L, pts.last().timeMillis)
        assertTrue("sharp corner survives thinning", pts.contains(cornerPoint))
        // Thinning never creates a fake > 30-minute gap on a continuous straight highway.
        for (i in 1 until pts.size) {
            assertTrue(
                "gap stayed <= 30 min",
                pts[i].timeMillis - pts[i - 1].timeMillis <= Trail.SEGMENT_GAP_MS,
            )
        }
    }

    @Test fun smoothsMicroWigglesWhileKeepingEndpointsAndLongIntersectionsTight() {
        val raw = listOf(
            TrailPoint(lat0, lng0, baseTime),
            TrailPoint(lat0 + 0.004, lng0, baseTime + 30_000L), // ~444 m leg
            TrailPoint(lat0 + 0.004, lng0 + 0.004, baseTime + 60_000L), // ~430 m leg
        )
        val smoothed = Trail.smooth(raw)
        assertEquals(raw.first(), smoothed.first())
        assertEquals(raw.last(), smoothed.last())
        assertEquals(4, smoothed.size)
        // Bevel points stay within MAX_SMOOTH_OFFSET_METERS (~15 m) of the true intersection.
        val corner = raw[1]
        assertTrue(Trail.distanceMeters(corner.lat, corner.lng, smoothed[1].lat, smoothed[1].lng) <= 15.5)
        assertTrue(Trail.distanceMeters(corner.lat, corner.lng, smoothed[2].lat, smoothed[2].lng) <= 15.5)
    }

    @Test fun fadeStopsRampByMinutesTowardLiveDot() {
        // 20-minute trip: tail fades cleanly even though trip is much shorter than 8 hours.
        val seg = listOf(
            TrailPoint(lat0, lng0, baseTime - 20 * min),
            TrailPoint(lat0 + 0.002, lng0, baseTime - 10 * min),
            TrailPoint(lat0 + 0.004, lng0, baseTime),
        )
        val stops = Trail.fadeStops(seg, nowMillis = baseTime)
        assertEquals(6, stops.size)
        // Strictly increasing progress in [0.0, 1.0].
        for (i in 1 until stops.size) {
            assertTrue(stops[i].first > stops[i - 1].first)
        }
        assertEquals(Trail.FADE_MIN_ALPHA, stops.first().second, 0.01)
        assertEquals(Trail.FADE_MAX_ALPHA, stops.last().second, 0.01)
        // Midpoint (10 min old) sits halfway between faint and bright.
        val midAlpha = stops[3].second // 0.6 progress -> 8 min old -> brighter than 0.5
        assertTrue(midAlpha > stops.first().second && midAlpha < stops.last().second)
    }

    @Test fun splitsSegmentsAcrossGapsOverThirtyMinutes() {
        val pts = listOf(
            TrailPoint(lat0, lng0, baseTime),
            TrailPoint(lat0 + 0.001, lng0, baseTime + 5 * min),
            // 30 min exact stays connected.
            TrailPoint(lat0 + 0.002, lng0, baseTime + 35 * min),
            // 31 min gap splits into a new segment.
            TrailPoint(lat0 + 0.050, lng0, baseTime + 66 * min),
            TrailPoint(lat0 + 0.051, lng0, baseTime + 68 * min),
            // Another 40 min gap with only one isolated point -> dropped (needs >= 2 points).
            TrailPoint(lat0 + 0.090, lng0, baseTime + 108 * min),
        )
        val segs = Trail.segments(pts, nowMillis = baseTime + 2 * hour)
        assertEquals(2, segs.size)
        assertEquals(3, segs[0].size)
        assertEquals(2, segs[1].size)
    }

    @Test fun connectsFinalSegmentToLiveDotOnlyWhenRecent() {
        val pts = listOf(
            TrailPoint(lat0, lng0, baseTime),
            TrailPoint(lat0 + 0.001, lng0, baseTime + 2 * min),
        )
        // Recent live dot 20 m further extends the segment to 3 points.
        val connected = Trail.segments(
            pts,
            nowMillis = baseTime + 3 * min,
            liveLat = lat0 + 0.0012,
            liveLng = lng0,
            liveTimeMillis = baseTime + 3 * min,
        )
        assertEquals(1, connected.size)
        assertEquals(3, connected[0].size)

        // Stale gap (> 30 min) does not draw a straight jump to the live dot.
        val separated = Trail.segments(
            pts,
            nowMillis = baseTime + 45 * min,
            liveLat = lat0 + 0.02,
            liveLng = lng0,
            liveTimeMillis = baseTime + 45 * min,
        )
        assertEquals(1, separated.size)
        assertEquals(2, separated[0].size)
    }

    @Test fun encodeDecodeRoundTripsCompactly() {
        assertNull(Trail.encode(emptyList()))
        assertEquals(emptyList<TrailPoint>(), Trail.decode(null))
        assertEquals(emptyList<TrailPoint>(), Trail.decode("v2:1,2,3"))
        assertEquals(emptyList<TrailPoint>(), Trail.decode("v1:bad,data"))

        val sample = (0 until Trail.MAX_POINTS).map { i ->
            TrailPoint(lat0 + i * 0.00041, lng0 - i * 0.00027, baseTime + i * 30_000L)
        }
        val encoded = Trail.encode(sample)
        assertNotNull(encoded)
        assertTrue("240 points stay under 4 KB (was ${encoded!!.length} B)", encoded.length < 4096)

        val decoded = Trail.decode(encoded)
        assertEquals(sample.size, decoded.size)
        for (i in sample.indices) {
            assertEquals(sample[i].lat, decoded[i].lat, 0.000015)
            assertEquals(sample[i].lng, decoded[i].lng, 0.000015)
            assertEquals((sample[i].timeMillis / 1000L) * 1000L, decoded[i].timeMillis)
        }
    }
}
