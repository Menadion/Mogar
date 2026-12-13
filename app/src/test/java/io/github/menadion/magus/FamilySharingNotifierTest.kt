package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilySharingNotifierTest {
    private val now = 1_000_000_000L

    private fun member(
        uid: String,
        name: String,
        sharing: Boolean = true,
        label: String? = null,
        personId: String? = null,
        pairedAtMillis: Long? = null,
        lat: Double? = 14.5,
        lng: Double? = 121.0,
        battery: Int? = 80,
        updatedAtMillis: Long? = now - 60_000L,
        joinedAtMillis: Long? = now - 60 * 60_000L,
    ) = Member(
        uid = uid,
        name = name,
        lat = lat,
        lng = lng,
        battery = battery,
        updatedAtMillis = updatedAtMillis,
        sharing = sharing,
        joinedAtMillis = joinedAtMillis,
        personId = personId,
        pairedAtMillis = pairedAtMillis,
        sharingLabel = label,
    )

    @Test fun activeSharersExcludesSelfPausedQuietWaitingAndMyOtherPairedPhones() {
        val all = listOf(
            member("me-1", "Kai", sharing = true, label = "School", personId = "p-kai"),
            member("me-2", "", sharing = true, label = "Other", personId = "p-kai", pairedAtMillis = 2_000L),
            member("u-1", "Lorna", sharing = true, label = null, updatedAtMillis = now - QUIET_AFTER_MS),
            member("u-2", "Dadie", sharing = true, label = "Work", updatedAtMillis = now - 60_000L),
            member("u-3", "Jen", sharing = false, label = "Stale"),
            member("u-4", "QuietOne", sharing = true, label = "Old", updatedAtMillis = now - QUIET_AFTER_MS - 1L),
            member("u-5", "WaitingOne", sharing = true, lat = null, lng = null, updatedAtMillis = null, joinedAtMillis = now - 60_000L),
        )
        val result = activeSharers(all, myUid = "me-1", myPersonId = "p-kai", now = now)
        assertEquals(
            listOf(
                ActiveSharer("u-2", "Dadie", "Work"),
                ActiveSharer("u-1", "Lorna", null),
            ),
            result,
        )
    }

    @Test fun pairedOtherProfileAppearsOnceWithWinningPhonesLabel() {
        val all = listOf(
            member("m-anchor", "Mamie", sharing = false, label = null, personId = "p-mom", battery = 90),
            member("m-child", "", sharing = true, label = "Market", personId = "p-mom", pairedAtMillis = 2_000L, battery = 50),
        )
        val result = activeSharers(all, myUid = "me", myPersonId = null, now = now)
        assertEquals(listOf(ActiveSharer("m-anchor", "Mamie", "Market")), result)
    }

    @Test fun formatSharersAndFocusUidHandleOneAndMany() {
        val one = listOf(ActiveSharer("u-1", "Dadie", "Work"))
        assertEquals("Dadie (Work)", formatSharers(one))
        assertEquals("u-1", focusUidFor(one))

        val many = listOf(
            ActiveSharer("u-1", "Dadie", "Work"),
            ActiveSharer("u-2", "Lorna", null),
        )
        assertEquals("Dadie (Work), Lorna", formatSharers(many))
        assertNull(focusUidFor(many))
        assertNull(focusUidFor(emptyList()))
    }

    @Test fun sharerTrackerPingsOnlyOnOffToOnOnceActive() {
        val tracker = SharerTracker()
        // Seed with u-1 switch ON (quiet) and u-2 switch ON (active): no ping.
        assertFalse(tracker.update(switchOnUids = setOf("u-1", "u-2"), activeUids = setOf("u-2")))
        // Quiet u-1 starts sending again without toggling off->on: no ping.
        assertFalse(tracker.update(switchOnUids = setOf("u-1", "u-2"), activeUids = setOf("u-1", "u-2")))
        // u-3 turns switch ON, but position hasn't landed yet (still quiet/waiting): no ping yet.
        assertFalse(tracker.update(switchOnUids = setOf("u-1", "u-2", "u-3"), activeUids = setOf("u-1", "u-2")))
        // u-3's first position lands -> now active -> PING!
        assertTrue(tracker.update(switchOnUids = setOf("u-1", "u-2", "u-3"), activeUids = setOf("u-1", "u-2", "u-3")))
        // Steady state: no repeat ping.
        assertFalse(tracker.update(switchOnUids = setOf("u-1", "u-2", "u-3"), activeUids = setOf("u-1", "u-2", "u-3")))
        // u-3 turns OFF, then back ON with an already-fresh position -> immediate PING.
        assertFalse(tracker.update(switchOnUids = setOf("u-1", "u-2"), activeUids = setOf("u-1", "u-2")))
        assertTrue(tracker.update(switchOnUids = setOf("u-1", "u-2", "u-3"), activeUids = setOf("u-1", "u-2", "u-3")))
        // u-4 turns ON then OFF before sending a position -> no ping.
        assertFalse(tracker.update(switchOnUids = setOf("u-1", "u-2", "u-3", "u-4"), activeUids = setOf("u-1", "u-2", "u-3")))
        assertFalse(tracker.update(switchOnUids = setOf("u-1", "u-2", "u-3"), activeUids = setOf("u-1", "u-2", "u-3")))
        // Reset re-seeds silently.
        tracker.reset()
        assertFalse(tracker.update(switchOnUids = setOf("u-1", "u-2", "u-3"), activeUids = setOf("u-1", "u-2", "u-3")))
    }
}
