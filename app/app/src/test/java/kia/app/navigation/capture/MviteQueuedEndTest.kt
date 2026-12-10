package kia.app.navigation.capture

import kia.app.protocol.adapter.MviteReconnectStatus.*
import org.junit.Assert.*
import org.junit.Test

class MviteQueuedEndTest {
    @Test fun onlyAnExplicitStopForTheUnchangedRouteCanCrossAWatchdogReopen() {
        val queue = MviteQueuedEnd()
        val route = Any()
        val off = queue.admit()
        assertTrue(queue.mayEnd(off, route, route, true, WAITING))
        assertTrue(queue.mayEnd(off, route, route, true, SAME_ADAPTER))
        assertFalse(queue.mayEnd(off, route, route, false, SAME_ADAPTER))
        assertFalse(queue.mayEnd(off, route, route, true, NONE))
        assertFalse(queue.mayEnd(off, route, Any(), true, WAITING))
        assertFalse(queue.mayEnd(off, null, null, true, SAME_ADAPTER))
    }

    @Test fun newerDeliveredEventPreventsDelayedStopEvenIfStateWasUnchanged() {
        val queue = MviteQueuedEnd()
        val early = queue.admit()
        val queuedStop = queue.admit()
        val direct = queue.admit()
        val route = Any()
        queue.delivered(early)
        assertTrue(queue.mayEnd(queuedStop, route, route, true, WAITING))
        queue.delivered(direct)
        queue.delivered(early)
        assertFalse(queue.mayEnd(queuedStop, route, route, true, SAME_ADAPTER))
    }
}
