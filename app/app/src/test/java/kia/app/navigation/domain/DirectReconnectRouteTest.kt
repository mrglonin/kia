package kia.app.navigation.domain

import kia.app.core.settings.AppSettings
import kia.app.navigation.domain.NavigationFeature.SourceSelection
import kia.app.protocol.adapter.DirectReconnectStatus
import kia.app.protocol.adapter.DirectRouteSession
import kia.app.navigation.domain.DirectReconnectRoute.Action.*
import org.junit.Assert.*
import org.junit.Test

class DirectReconnectRouteTest {
    private val route = DirectReconnectRoute()
    private val ready = DirectRouteSession(2L, ynkProfile = true)

    @Test fun activeRouteWaitsForIdentityThenRebindsWithoutAnyRouteMetric() {
        assertEquals(WAIT, route.action(true, true, DirectRouteSession(0, ynkProfile = true), DirectReconnectStatus.WAITING))
        assertEquals(WAIT, route.action(true, true, ready, DirectReconnectStatus.WAITING))
        assertEquals(REBIND, route.action(true, true, ready, DirectReconnectStatus.SAME_ADAPTER))
    }
    @Test fun disconnectedPortOrUnverifiedAdapterNeverResume() {
        assertEquals(RESET, route.action(true, true, null, DirectReconnectStatus.SAME_ADAPTER))
        assertEquals(RESET, route.action(true, true, DirectRouteSession(0, ynkProfile = true), DirectReconnectStatus.SAME_ADAPTER))
        assertEquals(RESET, route.action(true, true, ready, DirectReconnectStatus.NONE))
    }
    @Test fun otherProfilesAndRoutesNeverRetainOrResume() {
        for (status in DirectReconnectStatus.values()) {
            assertEquals(RESET, route.action(false, true, ready, status))
            assertEquals(RESET, route.action(true, false, ready, status))
        }
    }
    @Test fun serviceRefreshResetsOnlyWhenTheImportedSelectionChanged() {
        // A fresh install and a restored 7.10 setting both resolve to mode 3 with the YNK profile.
        val ynk = SourceSelection(AppSettings.NAV_SOURCE_DIRECT, ynk = true)
        val mvite = SourceSelection(AppSettings.NAV_SOURCE_DIRECT, ynk = false)
        val dgis = SourceSelection(AppSettings.NAV_SOURCE_2GIS, ynk = false)
        for (previous in listOf(ynk, mvite, dgis)) {
            assertFalse(previous.copy().replacesDirect(previous))
            for (target in listOf(ynk, mvite, dgis) - previous) {
                assertTrue(target.replacesDirect(previous))
            }
        }
    }

    @Test fun switchingProfilesCannotResumeOrStopTheOtherNavigatorsRoute() {
        for (ynk in listOf(true, false)) {
            val old = DirectRouteSession(7, ynkProfile = ynk)
            val next = DirectRouteSession(7, ynkProfile = !ynk)
            assertTrue(old.matches(7, ynk))
            assertFalse(old.matches(7, !ynk))
            assertFalse(old.matches(8, ynk))
            for (status in DirectReconnectStatus.values()) {
                assertEquals(RESET, route.action(true, true, next, status, old))
                route.endedWhileWaiting(old)
                assertEquals(RESET, route.action(true, false, next, status, old))
                route.cancel()
            }
        }
    }

    @Test fun oldAndOfflineManeuversCannotReopenTheNewPortsVisualOutput() {
        route.rebound(ready)
        assertFalse(route.freshManeuver(DirectRouteSession(0, ynkProfile = true)))
        assertFalse(route.freshManeuver(DirectRouteSession(1, ynkProfile = true)))
        assertFalse(route.freshManeuver(DirectRouteSession(ready.usbEpoch, ynkProfile = true)))
        assertTrue(route.holdsVisual(ready))
        assertFalse(route.holdsVisual(null)) // Core Bridge and 2GIS send without a direct session.
        assertTrue(route.freshManeuver(ready))
        assertFalse(route.holdsVisual(ready))
    }
    @Test fun endedRouteDuringWaitCanOnlyDeliverStopToSameVerifiedAdapterOnce() {
        val old = DirectRouteSession(1, ynkProfile = true)
        route.endedWhileWaiting(old)
        assertEquals(WAIT, route.action(true, false, ready, DirectReconnectStatus.WAITING, old))
        assertEquals(RESET, route.action(false, false, ready, DirectReconnectStatus.SAME_ADAPTER, old))
        assertEquals(RESET, route.action(true, false, ready, DirectReconnectStatus.NONE, old))
        assertEquals(RESET, route.action(true, false, ready, DirectReconnectStatus.SAME_ADAPTER, DirectRouteSession(1, ynkProfile = true)))
        assertEquals(SEND_STOP, route.action(true, false, ready, DirectReconnectStatus.SAME_ADAPTER, old))
        route.cancel() // Successful OFF, new route or explicit source change.
        assertEquals(RESET, route.action(true, false, ready, DirectReconnectStatus.SAME_ADAPTER, old))
    }
    @Test fun eachAdditionalReopenRequiresItsOwnFreshManeuver() {
        route.rebound(ready)
        val third = DirectRouteSession(3, ynkProfile = true)
        route.rebound(third)
        assertFalse(route.freshManeuver(ready))
        assertTrue(route.holdsVisual(third))
        route.cancel()
        assertFalse(route.holdsVisual(third))
    }
}
