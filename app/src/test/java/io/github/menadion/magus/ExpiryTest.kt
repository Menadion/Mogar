package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// Expiry.isExpired decides when the app tries to clear another member's record (M's calls,
// 2026-12-08). The rules decide whether it may; this only has to never try on a record that is not
// past the window. The failure that matters is a real member deleted, so the edges are pinned.
class ExpiryTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 1_800_000_000_000L

    @Test fun noSeenAtNeverExpires() {
        // A phone still on 0.15.3 or older never writes seenAt; those records are left alone.
        assertFalse(Expiry.isExpired(null, now))
    }

    @Test fun thirteenDaysIsNotExpired() {
        assertFalse(Expiry.isExpired(now - 13 * day, now))
    }

    @Test fun exactlyFourteenDaysIsNotYetExpired() {
        assertFalse(Expiry.isExpired(now - 14 * day, now))
    }

    @Test fun pastFourteenDaysIsExpired() {
        assertTrue(Expiry.isExpired(now - 14 * day - 1, now))
    }

    @Test fun aSeenAtAheadOfThisPhonesClockIsNotExpired() {
        // This phone's clock runs slow, or the other phone just wrote: never a reason to clear.
        assertFalse(Expiry.isExpired(now + 3 * day, now))
    }

    @Test fun theWindowMatchesTheRules() {
        // The rules hold the real 14; the app's copy has to agree or it tries at the wrong time.
        val rules = File("../firestore.rules").readText()
        assertTrue(rules.contains("duration.value(${Expiry.EXPIRE_DAYS}, 'd')"))
    }
}

// Every write to this phone's own member record has to carry seenAt, or it stops counting as a
// check-in and a live phone could be cleared as expired. Family.kt routes them through stampSet and
// stampUpdate, in a transaction or not; this pins that no plain set or update has crept back in for a member record. The
// plain writes allowed are to the family document, its code and pairing codes, which are not member
// records, and one transaction whose member record is stamped before it goes in. A new plain write fails
// here and has to be looked at: stamp it, or add it below.
class FamilyWritesTest {
    private val allowed = listOf(
        "change.set(family, mapOf(",                 // create: the family document
        "it.update(db.collection(\"families\").document(code), \"name\", name)", // renameFamily: the family document
        "if (orphaned) change.update(family, \"createdBy\", next)", // handOnIfOrphaned: the family document
        "== uid) change.update(family, \"createdBy\", next)",       // leave: handing the family on
        "ref.set(mapOf(",                            // generatePairCode: a pairs document
        "link.update(ref, claim).stampSet(memberRef, linked)", // redeemPairCode: a pairs document, then a stamped record
        "change.set(joinCodeRef(address)",           // changeCode: the family's current code
        "change.set(lookupRef(code)",                // changeCode: the code's lookup
        "join.update(ref, claim).set(memberRef, joining)", // redeemPairCode: joining is built by stamp()
    )

    @Test fun everyMemberWriteIsStamped() {
        val source = File("src/main/java/io/github/menadion/magus/Family.kt").readLines()
        val plain = source.filter { Regex("""\.(set|update)\(""").containsMatchIn(it) }
            .map { it.trim() }
        val unexplained = plain.filter { line -> allowed.none { line.contains(it) } }
        assertEquals("plain writes in Family.kt that carry no seenAt", emptyList<String>(), unexplained)
        assertEquals("one of the allowed plain writes has moved or gone", allowed.size, plain.size)
    }
}
