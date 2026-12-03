package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Test

// PersonColors.assign (People.kt): every phone must agree on each person's colour, and nobody shares
// one until the eight-colour palette runs out. Family.cleanCode: a typed or pasted family code is
// cleaned to the letters a code can hold (no I, no O), upper-cased, six at most.
class ColorsAndCodeTest {
    private val eight = listOf("kQ2", "zz9", "A1b", "m0m", "x", "Rr7", "pairs", "uid-8")

    @Test fun eightPeopleGetEightColours() {
        assertEquals(8, PersonColors.assign(eight).values.toSet().size)
    }

    @Test fun everyPhoneAgreesWhateverTheOrder() {
        assertEquals(PersonColors.assign(eight), PersonColors.assign(eight.reversed()))
    }

    @Test fun aNinthPersonReusesAColour() {
        val nine = PersonColors.assign(eight + "ninth")
        assertEquals(9, nine.size)
        assertEquals(8, nine.values.toSet().size)
    }

    @Test fun aRepeatedIdIsOnePerson() {
        assertEquals(1, PersonColors.assign(listOf("a", "a")).size)
    }

    @Test fun aPastedCodeIsCleaned() {
        assertEquals("ABCDEF", Family.cleanCode("abc-def"))
        assertEquals("JRVPGQ", Family.cleanCode(" jrv pgq "))
    }

    @Test fun lettersACodeCannotHoldAreDropped() {
        assertEquals("ABCDEF", Family.cleanCode("AIOBCDEFG"))
        assertEquals("ABCD", Family.cleanCode("AB12CD"))
    }

    @Test fun onlySixAreKept() {
        assertEquals("ABCDEF", Family.cleanCode("ABCDEFGH"))
    }
}
