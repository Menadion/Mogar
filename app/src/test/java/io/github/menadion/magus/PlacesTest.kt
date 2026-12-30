package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlacesTest {
    private val now = 1_800_000_000_000L
    // ~111 m per 0.001 degree of latitude
    private val homeLat = 14.6000
    private val homeLng = 120.9800
    private fun latOffset(meters: Double) = homeLat + (meters / 111_195.0)

    private fun member(
        uid: String,
        name: String,
        lat: Double? = null,
        lng: Double? = null,
        sharing: Boolean = true,
        updatedAt: Long? = now - 60_000L,
        battery: Int? = 80,
        personId: String? = null,
        pairedAt: Long? = null,
    ) = Member(
        uid = uid,
        name = name,
        lat = lat,
        lng = lng,
        battery = battery,
        updatedAtMillis = updatedAt,
        sharing = sharing,
        personId = personId,
        pairedAtMillis = pairedAt,
    )

    private fun place(
        id: String = "home",
        name: String = "Home",
        radius: Int = 100,
        notify: Boolean = true,
        createdByUid: String = "me",
        createdByPersonId: String? = null,
    ) = FamilyPlace(
        id = id,
        name = name,
        lat = homeLat,
        lng = homeLng,
        radiusMeters = radius,
        iconKey = "home",
        colorHex = "#1F2430",
        notify = notify,
        createdByUid = createdByUid,
        createdByPersonId = createdByPersonId,
    )

    @Test fun cleanNameCollapsesWhitespaceAndCapsAt20() {
        assertEquals("Home", Places.cleanName("  Home  "))
        assertEquals("Lola's House", Places.cleanName("Lola's   House"))
        assertEquals("12345678901234567890", Places.cleanName("1234567890123456789012345"))
    }

    @Test fun clampRadiusAndFallbacks() {
        assertEquals(15, Places.clampRadius(5))
        assertEquals(35, Places.clampRadius(35))
        assertEquals(300, Places.clampRadius(999))
        assertEquals(PlaceIcon.HOME, PlaceIcon.fromKey("unknown"))
        assertEquals(PlaceSwatch.SLATE, PlaceSwatch.fromHex("invalid"))
        assertEquals(PlaceSwatch.TEAL, PlaceSwatch.fromHex("#0f6e66"))
    }

    @Test fun isMineHandlesUidAndPairedPhones() {
        val direct = place(createdByUid = "mamie1", createdByPersonId = null)
        assertTrue(direct.isMine("mamie1", null))
        assertFalse(direct.isMine("kai", null))

        // Paired before creating the place (createdByPersonId saved)
        val afterPair = place(createdByUid = "mamie1", createdByPersonId = "p-mamie")
        assertTrue(afterPair.isMine("mamie2", "p-mamie"))
        assertFalse(afterPair.isMine("kai", "p-kai"))

        // Paired after creating the place (createdByPersonId missing, matched via members list)
        val members = listOf(
            member("mamie1", "Mamie", personId = "p-mamie"),
            member("mamie2", "", personId = "p-mamie", pairedAt = now),
            member("kai", "Kai", personId = "p-kai"),
        )
        assertTrue(direct.isMine("mamie2", "p-mamie", members))
        assertFalse(direct.isMine("kai", "p-kai", members))
    }

    @Test fun circleRingIsClosedAndAroundExpectedRadius() {
        val ring = Places.circleRing(homeLat, homeLng, 150.0, steps = 48)
        assertEquals(49, ring.size)
        assertEquals(ring.first(), ring.last())
        for ((lng, lat) in ring) {
            val d = Places.distanceMeters(homeLat, homeLng, lat, lng)
            assertTrue("expected ~150m, got $d", d in 148.0..152.0)
        }
    }

    @Test fun arrivalTrackerSeedsWithoutPingingAndRespectsMakerOnlyRule() {
        val tracker = PlaceArrivalTracker()
        val myPin = place(id = "my-home", name = "Home", createdByUid = "me")
        val otherPin = place(id = "kai-work", name = "Work", createdByUid = "kai")
        val mutedPin = place(id = "my-park", name = "Park", notify = false, createdByUid = "me")

        val initial = listOf(
            member("me", "Mamie", lat = homeLat, lng = homeLng),
            member("lorna", "Lorna", lat = homeLat, lng = homeLng), // already inside on startup
            member("kai", "Kai", lat = latOffset(300.0), lng = homeLng),
        )
        // First snapshot seeds silently (8A)
        assertEquals(emptyList<PlaceArrivalTracker.Arrival>(), tracker.update(listOf(myPin, otherPin, mutedPin), initial, "me", null, now))

        // Kai enters my-home, kai-work, and my-park: ONLY my-home fires (2A)
        val entered = listOf(
            member("me", "Mamie", lat = homeLat, lng = homeLng),
            member("lorna", "Lorna", lat = homeLat, lng = homeLng),
            member("kai", "Kai", lat = latOffset(80.0), lng = homeLng),
        )
        val arrivals = tracker.update(listOf(myPin, otherPin, mutedPin), entered, "me", null, now)
        assertEquals(1, arrivals.size)
        assertEquals("my-home", arrivals[0].placeId)
        assertEquals("kai", arrivals[0].memberUid)
        assertEquals("Kai", arrivals[0].memberName)
    }

    @Test fun arrivalTrackerUsesExitBufferAndStaysSilentOnLeave() {
        val tracker = PlaceArrivalTracker()
        val myPin = place(id = "home", radius = 100, createdByUid = "me")
        val me = member("me", "Mamie", lat = latOffset(500.0), lng = homeLng)

        // Seed outside
        tracker.update(listOf(myPin), listOf(me, member("kai", "Kai", lat = latOffset(300.0), lng = homeLng)), "me", null, now)

        // Enter (90 m <= 100 m): fires once
        assertEquals(1, tracker.update(listOf(myPin), listOf(me, member("kai", "Kai", lat = latOffset(90.0), lng = homeLng)), "me", null, now).size)

        // Drift inside hysteresis buffer (110 m <= 100 + 15 m): still considered inside
        assertEquals(0, tracker.update(listOf(myPin), listOf(me, member("kai", "Kai", lat = latOffset(110.0), lng = homeLng)), "me", null, now).size)
        assertEquals(0, tracker.update(listOf(myPin), listOf(me, member("kai", "Kai", lat = latOffset(95.0), lng = homeLng)), "me", null, now).size)

        // Exit beyond 115 m: silent (4A)
        assertEquals(0, tracker.update(listOf(myPin), listOf(me, member("kai", "Kai", lat = latOffset(125.0), lng = homeLng)), "me", null, now).size)

        // Re-enter: fires again
        assertEquals(1, tracker.update(listOf(myPin), listOf(me, member("kai", "Kai", lat = latOffset(85.0), lng = homeLng)), "me", null, now).size)
    }

    @Test fun arrivalTrackerFoldsPairedPhonesAndIgnoresOwnPairedPhone() {
        val tracker = PlaceArrivalTracker()
        val myPin = place(id = "home", radius = 100, createdByUid = "me1", createdByPersonId = "p-me")

        val seed = listOf(
            member("me1", "Mamie", lat = latOffset(500.0), lng = homeLng, personId = "p-me"),
            member("me2", "", lat = latOffset(500.0), lng = homeLng, personId = "p-me", pairedAt = now - 1000L),
            member("kai1", "Kai", lat = latOffset(300.0), lng = homeLng, battery = 70, personId = "p-kai"),
            member("kai2", "", lat = latOffset(300.0), lng = homeLng, battery = 90, personId = "p-kai", pairedAt = now - 1000L),
        )
        assertEquals(0, tracker.update(listOf(myPin), seed, "me1", "p-me", now).size)

        // Own second phone moves inside -> ignored (no self-ping, 6A).
        // Both of Kai's paired phones move inside -> ONE arrival under anchor kai1 ("Kai").
        val moved = listOf(
            member("me1", "Mamie", lat = latOffset(500.0), lng = homeLng, personId = "p-me"),
            member("me2", "", lat = homeLat, lng = homeLng, personId = "p-me", pairedAt = now - 1000L),
            member("kai1", "Kai", lat = latOffset(40.0), lng = homeLng, battery = 70, personId = "p-kai"),
            member("kai2", "", lat = latOffset(45.0), lng = homeLng, battery = 90, personId = "p-kai", pairedAt = now - 1000L),
        )
        val arrivals = tracker.update(listOf(myPin), moved, "me1", "p-me", now)
        assertEquals(1, arrivals.size)
        assertEquals("kai1", arrivals[0].memberUid)
        assertEquals("Kai", arrivals[0].memberName)
    }

    @Test fun ringEntryDetectorSeedsRespectsNotifyBufferAndCooldown() {
        val detector = RingEntryDetector()
        val p1 = place(id = "p1", radius = 100, notify = true)
        val p2 = FamilyPlace("p2", "Mall", latOffset(400.0), homeLng, 100, "shop", "#1F2430", true, "other")
        val muted = FamilyPlace("m1", "Park", latOffset(600.0), homeLng, 100, "park", "#1F2430", false, "other")
        val list = listOf(p1, p2, muted)

        // Before places load: never triggers
        assertFalse(detector.onLocation(list, placesLoaded = false, homeLat, homeLng, 10_000L))
        // Seed outside p1 and p2
        assertFalse(detector.onLocation(list, placesLoaded = true, latOffset(250.0), homeLng, 10_000L))
        // Entering muted pin does not trigger
        assertFalse(detector.onLocation(list, placesLoaded = true, latOffset(600.0), homeLng, 20_000L))
        // Enter p1 -> triggers immediate upload
        assertTrue(detector.onLocation(list, placesLoaded = true, latOffset(80.0), homeLng, 30_000L))
        // Drift to 110 m from p1 (within 15 m buffer) and back to 80 m after cooldown -> still inside, no trigger
        assertFalse(detector.onLocation(list, placesLoaded = true, latOffset(110.0), homeLng, 65_000L))
        assertFalse(detector.onLocation(list, placesLoaded = true, latOffset(80.0), homeLng, 70_000L))
        // Enter p2 at 400 m (exits p1 too, triggers immediately)
        assertTrue(detector.onLocation(list, placesLoaded = true, latOffset(400.0), homeLng, 75_000L))
        // Re-enter p1 only 10 s later -> blocked by 30 s cooldown
        assertFalse(detector.onLocation(list, placesLoaded = true, latOffset(80.0), homeLng, 85_000L))
        // Leave p1 beyond 115 m, then re-enter after cooldown -> triggers again
        assertFalse(detector.onLocation(list, placesLoaded = true, latOffset(125.0), homeLng, 110_000L))
        assertTrue(detector.onLocation(list, placesLoaded = true, latOffset(80.0), homeLng, 115_000L))
    }

    @Test fun occupantsFoldsInsideUsesExitBufferAndPicksNearest() {
        val p1 = place(id = "home", radius = 100, notify = true)
        // Overlapping place 60 m north of home; notify=false still holds people inside (3A)
        val p2 = FamilyPlace("school", "School", latOffset(60.0), homeLng, 100, "school", "#2448A8", false, "me")

        val spots = listOf(
            Triple("near-home", latOffset(10.0), homeLng),      // 10 m from p1, 50 m from p2 -> p1
            Triple("near-school", latOffset(70.0), homeLng),    // 70 m from p1, 10 m from p2 -> p2
            Triple("wobble", latOffset(-110.0), homeLng),       // 110 m south of p1 (within 15 m buffer) -> stays in p1 if insideBefore
            Triple("far", latOffset(300.0), homeLng),           // outside both
        )

        val fresh = Places.occupants(listOf(p1, p2), spots)
        assertEquals(listOf("near-home"), fresh["home"])
        assertEquals(listOf("near-school"), fresh["school"])

        val sticky = Places.occupants(listOf(p1, p2), spots, insideBefore = mapOf("home" to setOf("wobble")))
        assertEquals(listOf("near-home", "wobble"), sticky["home"])
        assertEquals(listOf("near-school"), sticky["school"])
    }

    @Test fun adjustedZoomForRadiusOnlyMovesWhenOutOfComfortBand() {
        val ideal100 = Places.idealZoomForRadius(100, homeLat, 360f)
        // Already at ideal zoom for 100 m -> returns null (keeps streets steady)
        assertEquals(null, Places.adjustedZoomForRadius(ideal100, 100, homeLat, 360f))
        // Very zoomed in (18.5) with 300 m radius -> zooms out
        val out = Places.adjustedZoomForRadius(18.5, 300, homeLat, 360f)
        assertTrue("expected zoom out, got $out", out != null && out < 18.5)
        // City zoom (11.0) with 15 m radius -> zooms in
        val zoomIn = Places.adjustedZoomForRadius(11.0, 15, homeLat, 360f)
        assertTrue("expected zoom in, got $zoomIn", zoomIn != null && zoomIn > 11.0)
    }
}
