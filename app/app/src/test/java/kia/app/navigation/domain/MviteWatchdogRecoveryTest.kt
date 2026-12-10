package kia.app.navigation.domain

import kia.app.navigation.capture.MviteNavigationMessage
import kia.app.protocol.adapter.MviteReconnectHandoff
import kia.app.protocol.adapter.MviteReconnectStatus
import kia.app.protocol.adapter.MviteRouteSession
import org.junit.Assert.*
import org.junit.Test

class MviteWatchdogRecoveryTest {
    // The head-unit report has an arrival time 34 seconds after the automatic USB reopen.
    @Test fun arrivalTimeResumesOnlyThePreviouslyActiveRouteOnItsConfirmedAdapter() {
        val gateway = MviteReconnectHandoff()
        val route = MviteReconnectRoute()
        val buffer = MvitePendingMetrics()
        val old = MviteRouteSession(11)
        val reopened = MviteRouteSession(12)
        val uid = "112233445566778899AABBCC"
        gateway.watchdogReopened(old, 11, 0, uid, 0)
        route.suspended(old, gateway.status(old, 11, 0, null, false, 0))
        val eta = MviteNavigationMessage(MviteNavigationMessage.Kind.ARRIVAL_TIME, null, 0.0, "14:30", 0, false)
        fun ready(now: Long, currentUid: String?) =
            route.canResume(reopened, buffer, now) { previous, candidate ->
                gateway.status(previous, 11, 12, currentUid, candidate === reopened, now)
            }
        assertFalse(ready(1_000L, null))
        assertFalse(ready(33_999L, uid))
        buffer.keep(reopened, eta, 34_000L)
        assertTrue(ready(34_000L, uid))
        assertEquals(listOf(eta), buffer.take(reopened, 34_000L))
        route.cancel() // The continuation is consumed on activation.
        buffer.keep(reopened, eta, 35_000L)
        assertFalse(ready(35_000L, uid))
        assertEquals(MviteReconnectStatus.NONE, gateway.status(old, 11, 12, uid.reversed(), true, 35_001L))
    }
}
