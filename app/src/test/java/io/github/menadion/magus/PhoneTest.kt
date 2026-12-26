package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Phone.clean runs on every keystroke and every paste. The failure that matters is a number saved
// wrong without a word: Call then rings a stranger (Build Log, code review 2026-12-23, bug 1).
class PhoneTest {
    private val ten = "9171234567"

    @Test fun aPastedNumberLosesItsCountryCode() {
        assertEquals(ten, Phone.clean("+639171234567"))
        assertEquals(ten, Phone.clean("+63 917 123 4567"))
        assertEquals(ten, Phone.clean("63-917-123-4567"))
        assertEquals(ten, Phone.clean("0063 917 123 4567"))
        assertEquals(ten, Phone.clean("+63 (0)917 123 4567"))
    }

    @Test fun aLocalNumberLosesItsZero() {
        assertEquals(ten, Phone.clean("09171234567"))
        assertEquals(ten, Phone.clean(ten))
    }

    @Test fun anEleventhDigitIsStillDropped() = assertEquals(ten, Phone.clean(ten + "8"))

    // One digit at a time, each cleaned before the next, as the field does it.
    @Test fun typingTheCountryCodeEndsAtTheSameNumber() {
        assertEquals(ten, "639171234567".fold("") { typed, digit -> Phone.clean(typed + digit) })
        assertEquals("63", Phone.clean("63"))
    }

    @Test fun onlyAWholeNumberOrNoneIsReadyToSave() {
        assertTrue(Phone.complete(""))
        assertTrue(Phone.complete(ten))
        assertFalse(Phone.complete("917123456"))
        assertFalse(Phone.complete("9"))
    }
}
