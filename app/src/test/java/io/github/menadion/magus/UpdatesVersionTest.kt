package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// isNewer (Updates.kt) decides whether a release is offered: compared number by number, never as
// text. A mistake here is silent either way: phones are never offered an update, or are offered the
// one they already have. The tag's leading "v" is stripped by the caller, so it never arrives here.
class UpdatesVersionTest {
    @Test fun comparedAsNumbersNotText() {
        assertTrue(Updates.isNewer("0.10", "0.9"))
        assertFalse(Updates.isNewer("0.9", "0.10"))
    }

    @Test fun aThirdPartIsNewerThanNone() {
        assertTrue(Updates.isNewer("0.14.1", "0.14"))
        assertFalse(Updates.isNewer("0.14", "0.14.1"))
    }

    @Test fun aMissingPartCountsAsZero() {
        assertFalse(Updates.isNewer("0.15", "0.15.0"))
        assertFalse(Updates.isNewer("0.15.0", "0.15"))
    }

    @Test fun theSameVersionIsNotNewer() {
        assertFalse(Updates.isNewer("0.15.2", "0.15.2"))
    }

    @Test fun aMinorBeatsAnyPatch() {
        assertTrue(Updates.isNewer("0.16", "0.15.9"))
        assertFalse(Updates.isNewer("0.15.9", "0.16"))
    }

    // Diagnostics.appVersion returns "?" when it cannot read the installed version. That reads as 0,
    // so any release is offered: pins today's behaviour.
    @Test fun anUnreadableInstalledVersionIsOfferedAnything() {
        assertTrue(Updates.isNewer("0.1", "?"))
    }

    // verdict: what a finished download is worth, from the version read out of the file.

    @Test fun theVersionPromisedAndNewerIsGood() =
        assertEquals(Updates.Download.IDLE, Updates.verdict("0.22.0", "0.22.0", "0.21.0"))

    @Test fun aReleaseHoldingAnotherVersionIsBroken() {
        assertEquals(Updates.Download.BROKEN, Updates.verdict("0.21.0", "0.22.0", "0.21.0"))
        assertEquals(Updates.Download.BROKEN, Updates.verdict("0.21.0", "0.21.0", "0.21.0"))
    }

    // A damaged copy is not the release's fault: called broken, that update was never offered again.
    @Test fun anUnreadableFileOnlyFailed() =
        assertEquals(Updates.Download.FAILED, Updates.verdict(null, "0.22.0", "0.21.0"))
}
