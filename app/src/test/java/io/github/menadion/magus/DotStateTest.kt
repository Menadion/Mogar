package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Test

// dotState (MemberCard.kt) is what a member's dot looks like: "active" (filled), "quiet" (hollow,
// nothing for over 15 minutes), "paused" (grey, sharing off), "waiting" (joined, no position yet,
// still inside the first 15 minutes; a row only, no dot). The edges are QUIET_AFTER_MS exactly.
class DotStateTest {
    private val now = 1_700_000_000_000L
    private val quietAfter = QUIET_AFTER_MS

    private fun placed(updatedAgo: Long?, sharing: Boolean = true) =
        Member("u", "u", lat = 14.6, lng = 121.0, battery = 50,
            updatedAtMillis = updatedAgo?.let { now - it }, sharing = sharing)

    private fun unplaced(joinedAgo: Long?) =
        Member("u", "u", lat = null, lng = null, battery = null, updatedAtMillis = null, sharing = true,
            joinedAtMillis = joinedAgo?.let { now - it })

    @Test fun sharingOffIsPausedWhateverElse() {
        assertEquals("paused", placed(updatedAgo = 1_000L, sharing = false).dotState(now))
        assertEquals("paused", placed(updatedAgo = 10 * quietAfter, sharing = false).dotState(now))
    }

    @Test fun aRecentPositionIsActive() {
        assertEquals("active", placed(updatedAgo = 2 * 60_000L).dotState(now))
    }

    @Test fun fifteenMinutesExactlyIsStillActive() {
        assertEquals("active", placed(updatedAgo = quietAfter).dotState(now))
        assertEquals("quiet", placed(updatedAgo = quietAfter + 1).dotState(now))
    }

    @Test fun joinedWithNoPositionWaitsForFifteenMinutes() {
        assertEquals("waiting", unplaced(joinedAgo = 5 * 60_000L).dotState(now))
        assertEquals("waiting", unplaced(joinedAgo = quietAfter).dotState(now))
        assertEquals("quiet", unplaced(joinedAgo = quietAfter + 1).dotState(now))
    }

    // Records made before joinedAt existed never wait: no position means quiet straight away.
    @Test fun anOldRecordWithNoPositionIsQuiet() {
        assertEquals("quiet", unplaced(joinedAgo = null).dotState(now))
    }

    // A position with no timestamp reads active. This is how a phone's own pending write arrives
    // (a server timestamp reads null until the server confirms it). Pins today's behaviour.
    @Test fun aPositionWithNoTimestampReadsActive() {
        assertEquals("active", placed(updatedAgo = null).dotState(now))
    }
}
