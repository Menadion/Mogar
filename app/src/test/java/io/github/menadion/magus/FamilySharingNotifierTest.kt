package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilySharingNotifierTest {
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
    ) = Member(
        uid = uid,
        name = name,
        lat = lat,
        lng = lng,
        battery = battery,
        updatedAtMillis = 1_000L,
        sharing = sharing,
        personId = personId,
        pairedAtMillis = pairedAtMillis,
        sharingLabel = label,
    )

    @Test fun activeSharersExcludesSelfPausedAndMyOtherPairedPhones() {
        val all = listOf(
            member("me-1", "Kai", sharing = true, label = "School", personId = "p-kai"),
            member("me-2", "", sharing = true, label = "Other", personId = "p-kai", pairedAtMillis = 2_000L),
            member("u-1", "Lorna", sharing = true, label = null),
            member("u-2", "Dadie", sharing = true, label = "Work"),
            member("u-3", "Jen", sharing = false, label = "Stale"),
        )
        val result = activeSharers(all, myUid = "me-1", myPersonId = "p-kai")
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
        val result = activeSharers(all, myUid = "me", myPersonId = null)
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

    @Test fun sharerTrackerSeedsSilentlyThenPingsOnlyOnNewArrivals() {
        val tracker = SharerTracker()
        assertFalse(tracker.update(setOf("u-1")))
        assertFalse(tracker.update(setOf("u-1")))
        assertTrue(tracker.update(setOf("u-1", "u-2")))
        assertFalse(tracker.update(setOf("u-2")))
        assertTrue(tracker.update(setOf("u-1", "u-2")))
        tracker.reset()
        assertFalse(tracker.update(setOf("u-1", "u-2")))
    }
}
