package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// Removing someone, changing the code, and telling the family who joined (M's calls, 2026-12-24).
// What the server allows is tested in tools/rules-test; this is what the app decides for itself.
class FamilyCodeTest {
    private fun member(uid: String, name: String, personId: String? = null, pairedAt: Long? = null) = Member(
        uid = uid, name = name, lat = null, lng = null, battery = null, updatedAtMillis = null,
        sharing = true, personId = personId, pairedAtMillis = pairedAt,
    )

    // Whose records go when someone is removed

    @Test fun removingSomeoneTakesOnlyThem() {
        val family = listOf("me" to null, "mum" to null, "pest" to null)
        assertEquals(listOf("pest"), Family.removalOf("pest", family, "me"))
    }

    @Test fun removingSomeoneTakesEveryPhoneLinkedToThem() {
        val family = listOf("me" to "p-me", "mum" to "p-mum", "pest" to "p-pest", "pest-tablet" to "p-pest")
        assertEquals(listOf("pest", "pest-tablet"), Family.removalOf("pest", family, "me"))
        assertEquals(listOf("pest", "pest-tablet"), Family.removalOf("pest-tablet", family, "me"))
    }

    // A lost phone of my own, or a stranger's that linked itself to me to stay out of sight.
    @Test fun removingAPhoneOnMyOwnProfileTakesThatPhoneAndNeverMe() {
        val family = listOf("me" to "p-me", "my-old-phone" to "p-me", "my-tablet" to "p-me", "mum" to null)
        assertEquals(listOf("my-old-phone"), Family.removalOf("my-old-phone", family, "me"))
    }

    @Test fun thisPhoneIsNeverRemoved() {
        assertEquals(emptyList<String>(), Family.removalOf("me", listOf("me" to null, "mum" to null), "me"))
    }

    // Codes

    @Test fun aNewCodeIsSixLettersThatCanBeTypedBack() {
        repeat(500) {
            val code = Family.randomCode()
            assertEquals(6, code.length)
            assertEquals(code, Family.cleanCode(code))
        }
    }

    // The rules refuse a code of any other shape, so the two have to agree on the letters.
    @Test fun theRulesAcceptTheLettersTheAppUses() {
        val pattern = Regex("""code\.matches\('(.+?)'\)""").find(File("../firestore.rules").readText())!!.groupValues[1]
        repeat(500) { assertTrue(Regex(pattern).matches(Family.randomCode())) }
        for (letter in 'A'..'Z') {
            assertEquals("$letter", Family.cleanCode("$letter").isNotEmpty(), Regex(pattern).matches("$letter".repeat(6)))
        }
    }

    // Who counts as having joined

    private val home = listOf(member("me", "Kai", "p-me"), member("mum", "Mum", "p-mum"), member("dad", "Dad"))

    // Someone joining under a held name has it for a moment before they get "Mum 2".
    @Test fun aNewcomerWithAHeldNameIsAnnouncedUnderTheNameTheyGet() {
        val known = setOf("me", "mum", "dad")
        assertEquals("Mum 2", newcomers(known, home + member("again", "Mum"), "me").single().name)
        assertEquals("Mum 2", newcomers(known, home + member("again", "Mum 2"), "me").single().name)
        assertEquals("Lola", newcomers(known, home + member("new", "Lola"), "me").single().name)
    }
    private val known = setOf("me", "mum", "dad")

    @Test fun nobodyNewIsNoNews() {
        assertEquals(emptyList<Newcomer>(), newcomers(known, home, "me"))
    }

    @Test fun someoneNewIsNamed() {
        val now = home + member("aunt", "Aunt")
        assertEquals(listOf(Newcomer("aunt", "Aunt", null, mine = false)), newcomers(known, now, "me"))
    }

    @Test fun severalAtOnceAreEachNamed() {
        val now = home + member("aunt", "Aunt") + member("uncle", "Uncle")
        assertEquals(listOf("aunt", "uncle"), newcomers(known, now, "me").map { it.uid })
    }

    @Test fun aSecondPhoneIsSaidToBeSomeonesAndNotAPersonWithNoName() {
        val now = home + member("tablet", "", "p-mum", pairedAt = 5)
        assertEquals(listOf(Newcomer("tablet", "", "Mum", mine = false)), newcomers(known, now, "me"))
    }

    @Test fun aPhoneLinkedToMeIsSaidToBeMine() {
        val now = home + member("tablet", "", "p-me", pairedAt = 5)
        assertEquals(listOf(true), newcomers(known, now, "me").map { it.mine })
    }

    @Test fun iAmNeverNewToMyself() {
        assertEquals(emptyList<Newcomer>(), newcomers(emptySet(), listOf(member("me", "Kai")), "me"))
    }
}
