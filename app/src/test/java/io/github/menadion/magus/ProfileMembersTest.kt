package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// profileMembers (People.kt) folds a paired person's phones into one entry. The anchor (earliest
// pairedAt, null first) keeps the name; the position comes from the phone that stands: sharing
// beats not sharing, then higher battery wins; with nobody sharing, the most recently seen stands
// and the entry reads paused. Phones sharing my own personId are left out. Unpaired members pass
// through untouched. Written before the paired-profile row bug (Build Log, 0.13 step 2) is touched.
class ProfileMembersTest {
    private val now = 1_700_000_000_000L

    private fun phone(
        uid: String, person: String?, pairedAt: Long? = null, sharing: Boolean = true,
        battery: Int = 50, seenAgoMin: Int = 1, placed: Boolean = true,
        trail: List<TrailPoint> = emptyList(),
    ) = Member(
        uid, "name-$uid",
        lat = if (placed) 14.0 + uid.length else null, lng = if (placed) 121.0 else null,
        battery = battery, updatedAtMillis = now - seenAgoMin * 60_000L, sharing = sharing,
        personId = person, pairedAtMillis = pairedAt, trail = trail,
    )

    @Test fun anUnpairedMemberPassesThroughUntouched() {
        val solo = phone("solo", person = null)
        assertEquals(listOf(solo), profileMembers(listOf(solo), myPersonId = null, now))
    }

    @Test fun myOtherPhoneIsLeftOut() {
        val mine = phone("mine", person = "me", pairedAt = 5)
        val other = phone("other", person = null)
        assertEquals(listOf(other), profileMembers(listOf(mine, other), myPersonId = "me", now))
    }

    @Test fun twoPhonesBecomeOneEntryNamedForTheAnchor() {
        val anchor = phone("a", person = "p", pairedAt = null)
        val second = phone("bb", person = "p", pairedAt = 10)
        val result = profileMembers(listOf(second, anchor), myPersonId = null, now)
        assertEquals(1, result.size)
        assertEquals("a", result[0].uid)
        assertEquals("name-a", result[0].name)
    }

    @Test fun aSharingPhoneBeatsAFullerOneThatIsNot() {
        val anchor = phone("a", person = "p", sharing = false, battery = 90)
        val second = phone("bb", person = "p", pairedAt = 10, sharing = true, battery = 20)
        val stood = profileMembers(listOf(anchor, second), myPersonId = null, now).single()
        assertEquals(second.lat, stood.lat)
        assertEquals(20, stood.battery)
        assertTrue(stood.sharing)
    }

    @Test fun amongSharersTheHigherBatteryStands() {
        val anchor = phone("a", person = "p", battery = 30)
        val second = phone("bb", person = "p", pairedAt = 10, battery = 70)
        val stood = profileMembers(listOf(anchor, second), myPersonId = null, now).single()
        assertEquals(second.lat, stood.lat)
        assertEquals(70, stood.battery)
    }

    // The trail is drawn joined to the dot, so it has to come from the same phone.
    @Test fun theTrailComesFromThePhoneTheDotFollows() {
        val homeTrail = listOf(TrailPoint(14.0, 121.0, now - 20 * 60_000L))
        val outTrail = listOf(TrailPoint(15.0, 121.0, now - 10 * 60_000L), TrailPoint(16.0, 121.0, now - 60_000L))
        val anchor = phone("a", person = "p", battery = 30, trail = homeTrail)
        val second = phone("bb", person = "p", pairedAt = 10, battery = 70, trail = outTrail)
        assertEquals(outTrail, profileMembers(listOf(anchor, second), myPersonId = null, now).single().trail)

        // A followed phone with no trail yet shows none, not the other phone's.
        val noTrail = phone("bb", person = "p", pairedAt = 10, battery = 70)
        assertEquals(emptyList<TrailPoint>(), profileMembers(listOf(anchor, noTrail), myPersonId = null, now).single().trail)
    }

    @Test fun withNobodySharingTheMostRecentlySeenStandsAndReadsPaused() {
        val anchor = phone("a", person = "p", sharing = false, seenAgoMin = 30)
        val second = phone("bb", person = "p", pairedAt = 10, sharing = false, seenAgoMin = 5)
        val stood = profileMembers(listOf(anchor, second), myPersonId = null, now).single()
        assertEquals(second.lat, stood.lat)
        assertEquals(second.updatedAtMillis, stood.updatedAtMillis)
        assertFalse(stood.sharing)
    }

    @Test fun withNoPhonePlacedTheAnchorStandsAsItIs() {
        val anchor = phone("a", person = "p", placed = false)
        val second = phone("bb", person = "p", pairedAt = 10, placed = false)
        assertEquals(listOf(anchor), profileMembers(listOf(anchor, second), myPersonId = null, now))
    }

    @Test fun theEntryKeepsThePlaceOfItsFirstPhone() {
        val before = phone("x", person = null)
        val second = phone("bb", person = "p", pairedAt = 10)
        val after = phone("y", person = null)
        val anchor = phone("a", person = "p")
        val uids = profileMembers(listOf(before, second, after, anchor), myPersonId = null, now).map { it.uid }
        assertEquals(listOf("x", "a", "y"), uids)
    }

    // One phone left at home, dead with 95% on its last report; the other out and still reporting.
    @Test fun aQuietPhoneWithMoreBatteryDoesNotHideTheLiveOne() {
        val anchor = phone("a", person = "p", battery = 95, seenAgoMin = 6 * 60)
        val second = phone("bb", person = "p", pairedAt = 10, battery = 20)
        val stood = profileMembers(listOf(anchor, second), myPersonId = null, now).single()
        assertEquals(second.lat, stood.lat)
        assertEquals(20, stood.battery)
        assertEquals("active", stood.dotState(now))
    }

    @Test fun withEveryoneQuietTheMostRecentlySeenStands() {
        val anchor = phone("a", person = "p", battery = 95, seenAgoMin = 6 * 60)
        val second = phone("bb", person = "p", pairedAt = 10, battery = 20, seenAgoMin = 30)
        assertEquals(second.lat, profileMembers(listOf(anchor, second), myPersonId = null, now).single().lat)
    }

    @Test fun aQuietPhoneStillBeatsAPausedOne() {
        val anchor = phone("a", person = "p", battery = 95, seenAgoMin = 30)
        val second = phone("bb", person = "p", pairedAt = 10, sharing = false, seenAgoMin = 1)
        val stood = profileMembers(listOf(anchor, second), myPersonId = null, now).single()
        assertEquals(anchor.lat, stood.lat)
        assertTrue(stood.sharing)
    }

    @Test fun groupPeopleMergesOtherMemberAndListsBothPhones() {
        val anchor = Person(phone("a", person = "p", sharing = false, battery = 90, seenAgoMin = 120), isYou = false)
        val second = Person(phone("bb", person = "p", pairedAt = 10, sharing = true, battery = 45, seenAgoMin = 1), isYou = false)
        val group = groupPeople(listOf(second, anchor), now).single()
        assertEquals("a", group.anchor.uid)
        assertEquals("name-a", group.anchor.name)
        assertTrue(group.anchor.member.sharing)
        assertEquals(45, group.anchor.member.battery)
        assertEquals(listOf("a", "bb"), group.children.map { it.uid })
    }

    @Test fun groupPeopleKeepsYouAsAnchorOnYourPairedPhones() {
        val main = Person(phone("a", person = "me", pairedAt = null, battery = 80), isYou = false)
        val you = Person(phone("bb", person = "me", pairedAt = 10, battery = 50), isYou = true, youLabel = "You")
        val group = groupPeople(listOf(main, you), now).single()
        assertEquals("bb", group.anchor.uid)
        assertTrue(group.anchor.isYou)
        assertEquals(listOf("bb", "a"), group.children.map { it.uid })
    }

    @Test fun groupPeopleLeavesUnpairedPersonWithoutChildren() {
        val solo = Person(phone("solo", person = null), isYou = false)
        val group = groupPeople(listOf(solo), now).single()
        assertEquals("solo", group.anchor.uid)
        assertEquals(emptyList<Person>(), group.children)
    }

    @Test fun pairCodeExpiryWindowAndRulesMatch() {
        val minute = 60_000L
        assertTrue(Family.isPairCodeExpired(null, now))
        assertFalse(Family.isPairCodeExpired(now - (9 * minute + 59_000L), now))
        assertFalse(Family.isPairCodeExpired(now - 10 * minute, now))
        assertTrue(Family.isPairCodeExpired(now - 10 * minute - 1, now))
        assertFalse(Family.isPairCodeExpired(now + 30_000L, now))
        val rules = File("../firestore.rules").readText()
        assertTrue(rules.contains("duration.value(${Family.PAIR_CODE_EXPIRY_MINUTES}, 'm')"))
    }
}
