package kia.app.navigation.domain

import kia.app.protocol.adapter.MviteReconnectStatus
import kia.app.protocol.adapter.MviteRouteSession
import kia.app.navigation.domain.MviteReconnectRoute.Action.*
import org.junit.Assert.*
import org.junit.Test

class MviteReconnectRouteTest {
    private val route = MviteReconnectRoute()
    private val ready = MviteRouteSession(2L)

    @Test fun activeRouteWaitsForIdentityThenRebindsWithoutAnyRouteMetric() {
        assertEquals(WAIT, route.action(true, true, MviteRouteSession(0), MviteReconnectStatus.WAITING))
        assertEquals(WAIT, route.action(true, true, ready, MviteReconnectStatus.WAITING))
        assertEquals(REBIND, route.action(true, true, ready, MviteReconnectStatus.SAME_ADAPTER))
    }
    @Test fun disconnectedPortOrUnverifiedAdapterNeverResume() {
        assertEquals(RESET, route.action(true, true, null, MviteReconnectStatus.SAME_ADAPTER))
        assertEquals(RESET, route.action(true, true, MviteRouteSession(0), MviteReconnectStatus.SAME_ADAPTER))
        assertEquals(RESET, route.action(true, true, ready, MviteReconnectStatus.NONE))
    }
    @Test fun otherProfilesAndRoutesNeverRetainOrResume() {
        for (status in MviteReconnectStatus.values()) {
            assertEquals(RESET, route.action(false, true, ready, status))
            assertEquals(RESET, route.action(true, false, ready, status))
        }
    }
    @Test fun oldAndOfflineManeuversCannotReopenTheNewPortsVisualOutput() {
        route.rebound(ready)
        assertFalse(route.freshManeuver(MviteRouteSession(0)))
        assertFalse(route.freshManeuver(MviteRouteSession(1)))
        assertFalse(route.freshManeuver(MviteRouteSession(ready.usbEpoch)))
        assertTrue(route.holdsVisual(ready))
        assertFalse(route.holdsVisual(null)) // Core Bridge and 2GIS send without an mVite session.
        assertTrue(route.freshManeuver(ready))
        assertFalse(route.holdsVisual(ready))
    }
    @Test fun endedRouteDuringWaitCanOnlyDeliverStopToSameVerifiedAdapterOnce() {
        val old = MviteRouteSession(1)
        route.endedWhileWaiting(old)
        assertEquals(WAIT, route.action(true, false, ready, MviteReconnectStatus.WAITING, old))
        assertEquals(RESET, route.action(false, false, ready, MviteReconnectStatus.SAME_ADAPTER, old))
        assertEquals(RESET, route.action(true, false, ready, MviteReconnectStatus.NONE, old))
        assertEquals(RESET, route.action(true, false, ready, MviteReconnectStatus.SAME_ADAPTER, MviteRouteSession(1)))
        assertEquals(SEND_STOP, route.action(true, false, ready, MviteReconnectStatus.SAME_ADAPTER, old))
        route.cancel() // Successful OFF, new route or explicit source change.
        assertEquals(RESET, route.action(true, false, ready, MviteReconnectStatus.SAME_ADAPTER, old))
    }
    @Test fun eachAdditionalReopenRequiresItsOwnFreshManeuver() {
        route.rebound(ready)
        val third = MviteRouteSession(3)
        route.rebound(third)
        assertFalse(route.freshManeuver(ready))
        assertTrue(route.holdsVisual(third))
        route.cancel()
        assertFalse(route.holdsVisual(third))
    }
}
