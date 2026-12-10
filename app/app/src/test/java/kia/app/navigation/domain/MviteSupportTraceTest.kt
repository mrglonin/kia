package kia.app.navigation.domain

import kia.app.navigation.capture.MviteNavigationMessage.Kind
import kia.app.protocol.adapter.MviteRouteSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MviteSupportTraceTest {
    @Test fun startupShowsLatestBufferedMetricThenActivationAndReplayWithoutRepeatedLogs() {
        val emitted = mutableListOf<String>()
        var time = 0L
        val trace = MviteStartupTrace({ time }, { emitted.add(it) })
        val session = MviteRouteSession(12)
        trace.received(session, Kind.ROUTE_DISTANCE, false, false)
        time = 200
        trace.received(session, Kind.REMAINING_TIME, false, false)
        time = 300
        trace.received(session, Kind.ROUTE_DISTANCE, false, false)
        time = 400
        trace.received(session, Kind.ROUTE_ACTIVE, true, false)
        trace.routeOn(maneuver = false)
        trace.replay(Kind.REMAINING_TIME)
        trace.replay(Kind.ROUTE_DISTANCE)
        repeat(500) { trace.received(session, Kind.ROUTE_DISTANCE, false, true) }
        assertEquals(listOf(
            "nav mvite last_cycle=observed",
            "nav mvite last_cycle rx=remaining_time phase=inactive age_ms=200",
            "nav mvite last_cycle rx=distance phase=inactive age_ms=100",
            "nav mvite last_cycle rx=route_on phase=inactive age_ms=0",
            "nav mvite last_cycle mode=NAV reason=route_on age_ms=0",
            "nav mvite last_cycle replay=remaining_time age_ms=0",
            "nav mvite last_cycle replay=distance age_ms=0",
            "nav mvite last_cycle rx=distance phase=active age_ms=0",
        ), trace.snapshot())
        assertEquals(7, emitted.size)
    }

    @Test fun endedCycleHasReasonAndNewCycleNeverInheritsOldMarksOrFreeText() {
        val trace = MviteStartupTrace({ 50L }, {})
        val first = MviteRouteSession(1)
        trace.received(first, Kind.MANEUVER, false, false)
        trace.routeOn(maneuver = true)
        trace.routeOff("route_loading_no_metrics")
        assertTrue(trace.snapshot().first().endsWith("ended"))
        assertTrue(trace.snapshot().last().contains("mode=COMPASS reason=no_metrics_timeout"))
        trace.received(first, Kind.ROUTE_ACTIVE, true, false)
        assertEquals(3, trace.snapshot().size)
        assertTrue(trace.snapshot().any { it.contains("previous_cycle mode=COMPASS reason=no_metrics_timeout") })
        trace.routeOff("private street name")
        assertFalse(trace.snapshot().any { it.contains("private") })
        val next = MviteRouteSession(2)
        trace.received(next, Kind.ARRIVAL_TIME, false, false)
        assertTrue(trace.snapshot().any { it.contains("previous_cycle mode=COMPASS reason=other") })
        assertFalse(trace.snapshot().any { it.contains("last_cycle mode=") || it.contains("rx=route_on") })
    }
}
