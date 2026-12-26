package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// What is left behind when a phone goes: who the family passes to, and what the phones linked to it
// are called (Build Log, code review 2026-12-23, bugs 3 and 13).
class FamilyHandOnTest {
    private fun member(uid: String, name: String, person: String? = null, pairedAt: Long? = null) = Member(
        uid, name, lat = null, lng = null, battery = null, updatedAtMillis = null, sharing = true,
        personId = person, pairedAtMillis = pairedAt,
    )

    @Test fun theFamilyGoesToWhoeverWasSeenLast() {
        assertEquals("b", Family.heir(listOf("a" to 10L, "b" to 30L, "c" to 20L)))
        assertEquals("a", Family.heir(listOf("a" to 10L, "b" to null)))
        assertNull(Family.heir(emptyList()))
    }

    // Two phones noticing at once have to pick the same person, whatever order the list came in.
    @Test fun aTiePicksTheSamePersonInAnyOrder() {
        assertEquals("b", Family.heir(listOf("a" to null, "b" to null)))
        assertEquals("b", Family.heir(listOf("b" to null, "a" to null)))
    }

    @Test fun aFamilyIsOrphanedOnlyOnceItsCreatorHasNoRecord() {
        val here = listOf("a" to 10L, "b" to 30L)
        assertNull(Family.heirOfOrphan("a", here))
        assertEquals("b", Family.heirOfOrphan("gone", here))
        assertNull(Family.heirOfOrphan(null, here))
        assertNull(Family.heirOfOrphan("gone", emptyList()))
    }

    @Test fun aFreeNameStaysAsItIs() = assertEquals("Mamie", Family.freeName("Mamie", listOf("Kai")))

    @Test fun aTakenNameGetsTheFirstFreeNumber() {
        assertEquals("Mamie 2", Family.freeName("Mamie", listOf("mamie")))
        assertEquals("Mamie 3", Family.freeName("Mamie", listOf("Mamie", "Mamie 2")))
        assertEquals("You 2", Family.freeName("You", emptyList()))
    }

    @Test fun aNumberedNameKeepsToTheCap() {
        val name = Family.freeName("Alexandria-Grace", listOf("Alexandria-Grace"))
        assertEquals("Alexandria-Gra 2", name)
        assertEquals(Family.MEMBER_NAME_MAX, name.length)
    }

    @Test fun aPairedPhoneNeedsNoNameWhileTheMainOneIsThere() {
        val all = listOf(member("main", "Mamie", "p"), member("second", "", "p", 10))
        assertFalse(Family.needsName(all, "second"))
        assertFalse(Family.needsName(all, "main"))
    }

    @Test fun onceTheMainPhoneIsGoneTheFirstOneLeftNeedsIt() {
        val all = listOf(member("third", "", "p", 20), member("second", "", "p", 10), member("kai", "Kai"))
        assertTrue(Family.needsName(all, "second"))
        assertFalse(Family.needsName(all, "third"))
        assertFalse(Family.needsName(all, "kai"))
    }

    // Unpaired by an older Mogar, which left the name empty.
    @Test fun aNamelessPhoneOfItsOwnNeedsOne() {
        val all = listOf(member("main", "Mamie", "p"), member("second", ""), member("other", ""))
        assertTrue(Family.needsName(all, "second"))
        assertTrue(Family.needsName(all, "other"))
        assertFalse(Family.needsName(all, "stranger"))
    }
}
