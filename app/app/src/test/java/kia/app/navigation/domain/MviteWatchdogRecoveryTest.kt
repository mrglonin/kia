package kia.app.navigation.domain

import kia.app.protocol.adapter.MviteReconnectHandoff
import kia.app.protocol.adapter.MviteRouteSession
import org.junit.Assert.*
import org.junit.Test

class MviteWatchdogRecoveryTest {
    // Repeated watchdog reopens in the CC4 Pro report. The 42-second gap between ETA events
    // must not force COMPASS or delay the next route-active frame once the UID is available.
    @Test fun repeatedVerifiedReopensDoNotRequireANewEtaOrReplayAnOldTurn() {
        val handoff = MviteReconnectHandoff()
        val route = MviteReconnectRoute()
        val uid = "112233445566778899AABBCC"
        var pinned = MviteRouteSession(11L)
        var preceding = 0L
        for (time in listOf(0L, 18_000L, 37_000L)) {
            val old = pinned
            val new = MviteRouteSession(old.usbEpoch + 1)
            handoff.watchdogReopened(old, old.usbEpoch, preceding, uid, time)
            fun decision(ready: MviteRouteSession, confirmed: String?, now: Long) = route.action(
                true, true, ready, handoff.status(old, old.usbEpoch, ready.usbEpoch, confirmed, true, now))
            assertEquals(MviteReconnectRoute.Action.WAIT, decision(new, null, time + 500L))
            assertEquals(MviteReconnectRoute.Action.REBIND, decision(new, uid, time + 1_000L))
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
