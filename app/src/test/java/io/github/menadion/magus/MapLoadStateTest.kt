package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Test

// resolveMapLoadState (MapLoading.kt) decides when the startup loading overlay lifts:
// map tiles and the first family list arrive together, capped by the 10-second timeout
// so a stalled Firestore read never traps the screen once the map is ready.
class MapLoadStateTest {
    @Test fun waitsWhileNeitherIsReady() {
        assertEquals(
            MapLoadState.LOADING,
            resolveMapLoadState(mapRendered = false, mapFailed = false, membersLoaded = false, timedOut = false),
        )
    }

    @Test fun waitsForMapWhenMembersArriveFirst() {
        assertEquals(
            MapLoadState.LOADING,
            resolveMapLoadState(mapRendered = false, mapFailed = false, membersLoaded = true, timedOut = false),
        )
    }

    @Test fun waitsForMembersWhenMapRendersFirst() {
        assertEquals(
            MapLoadState.LOADING,
            resolveMapLoadState(mapRendered = true, mapFailed = false, membersLoaded = false, timedOut = false),
        )
    }

    @Test fun doneOnceBothMapAndMembersAreReady() {
        assertEquals(
            MapLoadState.DONE,
            resolveMapLoadState(mapRendered = true, mapFailed = false, membersLoaded = true, timedOut = false),
        )
    }

    @Test fun liftsOnTimeoutWhenMapIsReadyEvenWithoutMembers() {
        assertEquals(
            MapLoadState.DONE,
            resolveMapLoadState(mapRendered = true, mapFailed = false, membersLoaded = false, timedOut = true),
        )
    }

    @Test fun slowOnTimeoutWhenMapStillNotRendered() {
        assertEquals(
            MapLoadState.SLOW,
            resolveMapLoadState(mapRendered = false, mapFailed = false, membersLoaded = false, timedOut = true),
        )
        assertEquals(
            MapLoadState.SLOW,
            resolveMapLoadState(mapRendered = false, mapFailed = false, membersLoaded = true, timedOut = true),
        )
    }

    @Test fun failedWhenMapFailsToLoad() {
        assertEquals(
            MapLoadState.FAILED,
            resolveMapLoadState(mapRendered = false, mapFailed = true, membersLoaded = true, timedOut = false),
        )
        assertEquals(
            MapLoadState.FAILED,
            resolveMapLoadState(mapRendered = false, mapFailed = true, membersLoaded = true, timedOut = true),
        )
    }

    @Test fun recoveryAfterFailureStillCompletes() {
        assertEquals(
            MapLoadState.DONE,
            resolveMapLoadState(mapRendered = true, mapFailed = true, membersLoaded = true, timedOut = false),
        )
    }
}
