package kia.app.navigation.domain

import kia.app.protocol.adapter.DirectReconnectHandoff
import kia.app.protocol.adapter.DirectRouteSession
import org.junit.Assert.*
import org.junit.Test

class DirectWatchdogRecoveryTest {
    // Repeated watchdog reopens in the CC4 Pro report. The 42-second gap between ETA events
    // must not force COMPASS or delay the next route-active frame once the UID is available.
    @Test fun repeatedVerifiedReopensDoNotRequireANewEtaOrReplayAnOldTurn() {
        val handoff = DirectReconnectHandoff()
        val route = DirectReconnectRoute()
        val uid = "112233445566778899AABBCC"
        var pinned = DirectRouteSession(11L, ynkProfile = true)
        var preceding = 0L
        for (time in listOf(0L, 18_000L, 37_000L)) {
            val old = pinned
            val new = DirectRouteSession(old.usbEpoch + 1, ynkProfile = true)
            handoff.watchdogReopened(old, old.usbEpoch, preceding, uid, time)
            fun decision(ready: DirectRouteSession, confirmed: String?, now: Long) = route.action(
                true, true, ready, handoff.status(old, old.usbEpoch, ready.usbEpoch, confirmed, true, now))
            assertEquals(DirectReconnectRoute.Action.WAIT, decision(new, null, time + 500L))
            assertEquals(DirectReconnectRoute.Action.REBIND, decision(new, uid, time + 1_000L))
            route.rebound(new)
            assertTrue(route.holdsVisual(new))
            assertFalse(route.freshManeuver(old))
            pinned = new
            preceding = old.usbEpoch
        }
        assertTrue(route.holdsVisual(pinned))
        assertTrue(route.freshManeuver(pinned))
    }
}
