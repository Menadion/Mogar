package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemberNameTest {
    private val sixteen = "Alexandria-Grace"

    @Test fun typingUpToCapIsAllowed() {
        assertEquals(sixteen, Family.capMemberName(sixteen.dropLast(1), sixteen))
    }

    @Test fun typingPastCapIsDropped() {
        assertEquals(sixteen, Family.capMemberName(sixteen, sixteen + "x"))
    }

    @Test fun longPasteIsCutToCap() {
        assertEquals(sixteen, Family.capMemberName("", sixteen + "xxxxxxxx"))
    }

    @Test fun existingLongNameCanShortenButNotGrow() {
        val old = "Much Longer Existing Name"
        assertEquals(old.dropLast(1), Family.capMemberName(old, old.dropLast(1)))
        assertEquals(old, Family.capMemberName(old, old + "x"))
    }

    @Test fun reservedYouIsRejectedRegardlessOfCaseOrSpaces() {
        assertTrue(Family.isNameTaken("You", emptyList()))
        assertTrue(Family.isNameTaken("you", emptyList()))
        assertTrue(Family.isNameTaken("  YOU  ", emptyList()))
    }

    @Test fun duplicateNameMatchesCaseInsensitivelyAndAcrossSpaces() {
        val existing = listOf("John", "Mary  Jane")
        assertTrue(Family.isNameTaken("John", existing))
        assertTrue(Family.isNameTaken("john", existing))
        assertTrue(Family.isNameTaken("  JOHN  ", existing))
        assertTrue(Family.isNameTaken("mary jane", existing))
    }

    @Test fun distinctAndBlankNamesPassTakenCheck() {
        assertFalse(Family.isNameTaken("Kai", listOf("John", "Mary")))
        assertFalse(Family.isNameTaken("   ", listOf("John", "Mary")))
    }
}
