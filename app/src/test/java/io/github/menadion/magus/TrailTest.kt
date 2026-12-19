package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Pins Trail's 8-hour window, drift filtering, older-half thinning, gap splitting, and compact
// delta wire format (M's rulings, 2026-12-19).
class TrailTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val baseTime = 1_800_000_000_000L

    // ~111 m per 0.001 degree of latitude.
    private val lat0 = 14.5995
    private val lng0 = 120.9842

    @Test fun rejectsCoarseAccuracyAndIndoorDrift() {
        var pts = emptyList<TrailPoint>()
        // Coarse (> 50 m) rejected.
        pts = Trail.append(pts, lat0, lng0, baseTime, accuracyMeters = 80f)
        assertEquals(0, pts.size)

        // First good fix accepted (<= 50 m).
        pts = Trail.append(pts, lat0, lng0, baseTime + 10_000L, accuracyMeters = 12f)
        assertEquals(1, pts.size)

        // ~11 m move (< 30 m) rejected as stationary drift.
        pts = Trail.append(pts, lat0 + 0.0001, lng0, baseTime + 40_000L, accuracyMeters = 8f)
        assertEquals(1, pts.size)

        // ~55 m move (>= 30 m) accepted.
        pts = Trail.append(pts, lat0 + 0.0005, lng0, baseTime + 70_000L, accuracyMeters = 10f)
        assertEquals(2, pts.size)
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

    @Test fun thinsOlderHalfOverLongEightHourTrip() {
        // Simulate 8 hours of steady motion at 30-second intervals (960 points -> ~240 km voyage).
        var pts = emptyList<TrailPoint>()
        val start = baseTime
        val steps = 960
        for (i in 0 until steps) {
            val t = start + i * 30_000L
            pts = Trail.append(pts, lat0 + i * 0.002, lng0 + i * 0.001, t, accuracyMeters = 8f, nowMillis = t)
        }
        assertTrue("capped at MAX_POINTS", pts.size <= Trail.MAX_POINTS)
        assertTrue("keeps meaningful density", pts.size >= Trail.MAX_POINTS / 2)
        // Earliest point survives thinning so the start of the 8-hour trip is not chopped off.
        assertEquals(start, pts.first().timeMillis)
        // Latest point is the final fix.
        assertEquals(start + (steps - 1) * 30_000L, pts.last().timeMillis)
        // Newest fixes stay at full 30-second spacing (untouched by older-half thinning).
        val lastGap = pts[pts.size - 1].timeMillis - pts[pts.size - 2].timeMillis
        assertEquals(30_000L, lastGap)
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
