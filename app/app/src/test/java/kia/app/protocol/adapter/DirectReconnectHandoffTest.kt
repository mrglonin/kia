package kia.app.protocol.adapter

import org.junit.Assert.assertEquals
import org.junit.Test
import kia.app.protocol.adapter.DirectReconnectStatus.*

class DirectReconnectHandoffTest {
    private val handoff = DirectReconnectHandoff()
    private val first = DirectRouteSession(7, ynkProfile = true)
    private val uid = "00112233445566778899AABB"

    @Test fun freshUidAndExactReplacementSessionAreRequiredEvenAfterPortReturns() {
        handoff.watchdogReopened(first, 7, 0, uid, 100)
        assertEquals(WAITING, handoff.status(first, 7, 0, null, false, 110))
        assertEquals(WAITING, handoff.status(first, 7, 8, null, true, 200))
        assertEquals(WAITING, handoff.status(first, 7, 8, uid, false, 300))
        assertEquals(SAME_ADAPTER, handoff.status(first, 7, 8, uid, true, 35100))
        assertEquals(NONE, handoff.status(DirectRouteSession(7, ynkProfile = true), 7, 8, uid, true, 35100))
    }

    @Test fun repeatedWatchdogWithVerifiedIntermediateUidKeepsOriginalTimeLimit() {
        val second = DirectRouteSession(8, ynkProfile = true)
        handoff.watchdogReopened(first, 7, 0, uid, 0)
        handoff.watchdogReopened(second, 8, 7, uid, 18000)
        assertEquals(SAME_ADAPTER, handoff.status(first, 8, 9, uid, true, 53000))
        assertEquals(SAME_ADAPTER, handoff.status(second, 8, 9, uid, true, 53000))
        assertEquals(NONE, handoff.status(first, 8, 9, uid, true, 90000))
        assertEquals(SAME_ADAPTER, handoff.status(second, 8, 9, uid, true, 90000))
        assertEquals(NONE, handoff.status(second, 8, 9, uid, true, 108000))
    }

    @Test fun missingIdentityChangedAdapterOrTransportBreakNeverRebindAnOldRoute() {
        handoff.watchdogReopened(first, 7, 0, null, 0)
        assertEquals(NONE, handoff.status(first, 7, 8, uid, true, 10))
        handoff.watchdogReopened(first, 7, 0, uid, 20)
        assertEquals(NONE, handoff.status(first, 7, 8, uid.reversed(), true, 30))
        assertEquals(NONE, handoff.status(first, 7, 8, uid, true, 40))
        handoff.watchdogReopened(first, 7, 0, uid, 50)
        assertEquals(NONE, handoff.status(first, 0, 0, null, false, 60))
        handoff.watchdogReopened(first, 7, 0, uid, 70)
        handoff.watchdogReopened(DirectRouteSession(8, ynkProfile = true), 8, 7, null, 90)
        assertEquals(NONE, handoff.status(first, 8, 9, uid, true, 100))
        handoff.watchdogReopened(first, 7, 0, uid, 110)
        handoff.clear()
        assertEquals(NONE, handoff.status(first, 7, 8, uid, true, 120))
    }
}
