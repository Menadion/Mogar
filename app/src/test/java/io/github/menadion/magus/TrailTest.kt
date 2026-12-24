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

    @Test fun gapsOverThirtyMinutesThatEndFarAwayAreBroken() {
        val pts = listOf(
            TrailPoint(lat0, lng0, baseTime),
            TrailPoint(lat0 + 0.001, lng0, baseTime + 5 * min),
            // 30 min exact stays connected.
            TrailPoint(lat0 + 0.002, lng0, baseTime + 35 * min),
            // 31 min gap that ends 5 km away.
            TrailPoint(lat0 + 0.050, lng0, baseTime + 66 * min),
            TrailPoint(lat0 + 0.051, lng0, baseTime + 68 * min),
            // Another 40 min gap, ending in a single point: still reached, by a broken line.
            TrailPoint(lat0 + 0.090, lng0, baseTime + 108 * min),
        )
        val runs = Trail.runs(pts, nowMillis = baseTime + 2 * hour)
        assertEquals(listOf("solid", "broken", "solid", "broken"), kinds(runs))
        assertEquals(listOf(3, 2, 2, 2), runs.map { it.points.size })
    }

    @Test fun joinsTheLiveDotSolidWhenRecentAndBrokenAfterALongGap() {
        val pts = listOf(
            TrailPoint(lat0, lng0, baseTime),
            TrailPoint(lat0 + 0.001, lng0, baseTime + 2 * min),
        )
        // Recent live dot 20 m further extends the segment to 3 points.
        val connected = Trail.runs(
            pts,
            nowMillis = baseTime + 3 * min,
            liveLat = lat0 + 0.0012,
            liveLng = lng0,
            liveTimeMillis = baseTime + 3 * min,
        )
        assertEquals(1, connected.size)
        assertEquals(3, connected[0].points.size)

        // 43 minutes later and 2 km away: broken, never a solid straight jump.
        val separated = Trail.runs(
            pts,
            nowMillis = baseTime + 45 * min,
            liveLat = lat0 + 0.02,
            liveLng = lng0,
            liveTimeMillis = baseTime + 45 * min,
        )
        assertEquals(listOf("solid", "broken"), kinds(separated))
    }

    // --- Stretches Mogar did not record (M's rulings, 2026-12-24) ---

    // A point `north` metres up the road from the start, `minutes` in.
    private fun at(north: Double, minutes: Double, offAfter: Boolean = false) =
        TrailPoint(lat0 + north / 111_195.0, lng0, baseTime + (minutes * min).toLong(), offAfter)

    private fun kinds(runs: List<TrailRun>) = runs.map { if (it.recorded) "solid" else "broken" }

    // Every run starts on the spot the one before it ended: no stretch is ever left empty.
    private fun assertNoHoles(runs: List<TrailRun>) {
        for (i in 1 until runs.size) {
            val end = runs[i - 1].points.last()
            val start = runs[i].points.first()
            assertEquals("hole before run $i", 0.0, Trail.distanceMeters(end.lat, end.lng, start.lat, start.lng), 0.01)
        }
    }

    @Test fun sharingOffForAFewMinutesIsBroken() {
        val pts = Trail.markOff(listOf(at(0.0, 0.0), at(100.0, 1.0))) + listOf(at(900.0, 9.0), at(1000.0, 10.0))
        val runs = Trail.runs(pts, nowMillis = baseTime + 11 * min)
        assertEquals(listOf("solid", "broken", "solid"), kinds(runs))
        assertEquals(2, runs[1].points.size)
        assertNoHoles(runs)
    }

    @Test fun sharingOffForOverThirtyMinutesIsBrokenNotEmpty() {
        val pts = Trail.markOff(listOf(at(0.0, 0.0), at(100.0, 1.0))) + listOf(at(5000.0, 90.0), at(5100.0, 91.0))
        val runs = Trail.runs(pts, nowMillis = baseTime + 92 * min)
        assertEquals(listOf("solid", "broken", "solid"), kinds(runs))
        assertNoHoles(runs)
    }

    @Test fun aLongStopWithSharingOnJoinsSolid() {
        val pts = listOf(at(0.0, 0.0), at(100.0, 1.0), at(320.0, 181.0), at(500.0, 182.0))
        val runs = Trail.runs(pts, nowMillis = baseTime + 183 * min)
        assertEquals(listOf("solid", "solid"), kinds(runs))
        assertNoHoles(runs)
        // The trip after the stop fades by its own minutes, not by the hours spent sitting there.
        assertEquals(at(320.0, 181.0).timeMillis, runs[1].points.first().timeMillis)
    }

    @Test fun turningUpAcrossTownAfterALongGapIsBroken() {
        val pts = listOf(at(0.0, 0.0), at(100.0, 1.0), at(4000.0, 121.0), at(4100.0, 122.0))
        val runs = Trail.runs(pts, nowMillis = baseTime + 123 * min)
        assertEquals(listOf("solid", "broken", "solid"), kinds(runs))
        assertNoHoles(runs)
    }

    @Test fun aShortOffStretchKeepsOneEvenFadeAndALongGapStartsANewOne() {
        val now = baseTime + 20 * min
        val short = Trail.runs(listOf(at(0.0, 0.0), at(700.0, 10.0, offAfter = true), at(900.0, 15.0), at(1200.0, 20.0)), now)
        assertEquals(baseTime, Trail.tripStart(short))
        // The solid run before the broken stretch is never brighter than the one after it begins.
        val before = Trail.runAlpha(short[0], now, Trail.tripStart(short))
        val after = Trail.fadeStops(short[2].points, now, Trail.tripStart(short)).first().second
        assertTrue("$before <= $after", before <= after)

        val stop = Trail.runs(listOf(at(0.0, 0.0), at(100.0, 1.0), at(320.0, 181.0), at(500.0, 182.0)), baseTime + 183 * min)
        assertEquals(baseTime + 181 * min, Trail.tripStart(stop))
        val town = Trail.runs(listOf(at(0.0, 0.0), at(100.0, 1.0), at(4000.0, 121.0), at(4100.0, 122.0)), baseTime + 123 * min)
        assertEquals(baseTime + 121 * min, Trail.tripStart(town))
    }

    @Test fun aLonePointBetweenTwoOffStretchesStillLinksThem() {
        val pts = listOf(at(0.0, 0.0), at(100.0, 1.0, offAfter = true), at(900.0, 9.0, offAfter = true), at(1700.0, 17.0), at(1800.0, 18.0))
        val runs = Trail.runs(pts, nowMillis = baseTime + 19 * min)
        assertEquals(listOf("solid", "broken", "broken", "solid"), kinds(runs))
        assertNoHoles(runs)
    }

    @Test fun theLiveDotIsJoinedByTheSameRule() {
        fun live(pts: List<TrailPoint>, north: Double, minutes: Double) = Trail.runs(
            pts, nowMillis = baseTime + (minutes * min).toLong(),
            liveLat = at(north, 0.0).lat, liveLng = lng0, liveTimeMillis = baseTime + (minutes * min).toLong(),
        )
        val pts = listOf(at(0.0, 0.0), at(100.0, 1.0))
        // Sitting still for two hours: the dot stays attached.
        live(pts, 120.0, 121.0).let { assertEquals(listOf("solid", "solid"), kinds(it)); assertNoHoles(it) }
        // Sharing back on somewhere with no good fix yet: broken up to the dot.
        live(Trail.markOff(pts), 900.0, 9.0).let { assertEquals(listOf("solid", "broken"), kinds(it)); assertNoHoles(it) }
        // Moving along with sharing on: one solid line.
        assertEquals(listOf("solid"), kinds(live(pts, 150.0, 1.5)))
    }

    @Test fun switchedOffAndBackOnInTheSameSpotLeavesNoBrokenStretch() {
        val off = Trail.markOff(listOf(at(0.0, 0.0), at(100.0, 1.0)))
        assertTrue(off.last().offAfter)
        val back = at(105.0, 3.0)
        val still = Trail.append(off, back.lat, back.lng, back.timeMillis, 8f)
        assertEquals(2, still.size)
        assertEquals(false, still.last().offAfter)
        // Too blurry to say it is the same spot: the mark stays.
        assertTrue(Trail.append(off, back.lat, back.lng, back.timeMillis, 60f).last().offAfter)
    }

    @Test fun thinningAndSpikesNeverTouchTheEndsOfAnOffStretch() {
        // A dead-straight road, where every interior point is equally droppable.
        val pts = (0 until 60).map { at(it * 100.0, it * 0.5, offAfter = it == 30) }
        val thinned = Trail.thin(pts, 12)
        assertEquals(12, thinned.size)
        assertTrue("start of the off stretch kept", pts[30] in thinned)
        assertTrue("end of the off stretch kept", pts[31] in thinned)

        // Out and back at speed looks like a spike, but the way back was not recorded.
        val spike = listOf(at(0.0, 0.0), at(30.0, 0.5), at(60.0, 1.0), at(560.0, 1.5, offAfter = true), at(70.0, 2.0), at(100.0, 2.5))
        assertEquals(spike, Trail.removeSpikes(spike))
    }

    @Test fun offMarksTravelInTheirOwnFieldAndOldPhonesStillReadTheTrail() {
        val pts = listOf(at(0.0, 0.0), at(100.0, 1.0, offAfter = true), at(900.0, 9.0), at(1000.0, 10.0, offAfter = true))
        assertNull(Trail.encodeOffs(emptyList()))
        assertNull(Trail.encodeOffs(pts.map { it.copy(offAfter = false) }))

        // The trail itself is written exactly as 0.20.x wrote it, so a phone still on it reads it whole.
        assertEquals(Trail.encode(pts.map { it.copy(offAfter = false) }), Trail.encode(pts))

        val back = Trail.decode(Trail.encode(pts), Trail.encodeOffs(pts))
        assertEquals(listOf(false, true, false, true), back.map { it.offAfter })
        // Real fixes land between whole seconds; the mark still finds its point after a save and a load.
        val ragged = pts.mapIndexed { i, p -> p.copy(timeMillis = p.timeMillis + 137L + i * 291L) }
        assertEquals(listOf(false, true, false, true), Trail.decode(Trail.encode(ragged), Trail.encodeOffs(ragged)).map { it.offAfter })
        // No marks, or marks that make no sense, never cost the trail.
        for (bad in listOf(null, "", "v2:1", "v1:", "v1:x,y")) {
            assertEquals(bad, listOf(false, false, false, false), Trail.decode(Trail.encode(pts), bad).map { it.offAfter })
        }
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
