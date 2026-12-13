package kia.app.navigation.domain

import kia.app.navigation.capture.DirectNavigationMessage.Kind
import kia.app.protocol.adapter.DirectRouteSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectSupportTraceTest {
    @Test fun startupShowsLatestBufferedMetricThenActivationAndReplayWithoutRepeatedLogs() {
        val emitted = mutableListOf<String>()
        var time = 0L
        val trace = DirectStartupTrace({ time }, { emitted.add(it) })
        val session = DirectRouteSession(12, ynkProfile = true)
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
            "nav ynk last_cycle=observed",
            "nav ynk last_cycle rx=remaining_time phase=inactive age_ms=200",
            "nav ynk last_cycle rx=distance phase=inactive age_ms=100",
            "nav ynk last_cycle rx=route_on phase=inactive age_ms=0",
            "nav ynk last_cycle mode=NAV reason=route_on age_ms=0",
            "nav ynk last_cycle replay=remaining_time age_ms=0",
            "nav ynk last_cycle replay=distance age_ms=0",
            "nav ynk last_cycle rx=distance phase=active age_ms=0",
        ), trace.snapshot())
        assertEquals(7, emitted.size)
    }

    @Test fun previewKeepsFirstWriteAndRetryButNoOtherProfileOrPreviousRoute() {
        var tick = 0L
        val trace = DirectStartupTrace({ tick }, {})
        val session = DirectRouteSession(7, ynkProfile = true)
        trace.calculation(session, ready = false, written = false)
        tick = 400L
        trace.calculation(session, ready = false, written = true)
        tick = 900L
        repeat(20) { trace.calculation(session, ready = true, written = true) }
        trace.calculation(DirectRouteSession(8, ynkProfile = false), ready = true, written = false)
        assertEquals(listOf(
            "nav ynk last_cycle=observed",
            "nav ynk last_cycle preview=loading calculation=blocked age_ms=900",
            "nav ynk last_cycle preview=loading calculation=written age_ms=500",
            "nav ynk last_cycle preview=ready calculation=written age_ms=0",
        ), trace.snapshot())
        trace.calculation(DirectRouteSession(9, ynkProfile = true), ready = true, written = true)
        assertFalse(trace.snapshot().any { "preview=loading" in it })
    }

    @Test fun reroutingAndTimeKeepOnlyFirstResultPerModeWithinEachYnkSession() {
        val emitted = mutableListOf<String>()
        val trace = DirectStartupTrace({ 1L }, { emitted.add(it) })
        val ynk = DirectRouteSession(1, ynkProfile = true)
        val other = DirectRouteSession(2, ynkProfile = false)
        repeat(100) {
            trace.rerouting(ynk, written = true)
            trace.rerouteText(ynk, written = true)
            trace.rerouteText(other, written = false)
            trace.eta(ynk, remaining = false, written = false)
            trace.eta(ynk, remaining = false, written = true)
            trace.eta(ynk, remaining = true, written = true)
            trace.rerouting(other, written = false)
            trace.eta(other, remaining = true, written = false)
        }
        assertEquals(listOf("nav ynk rerouting calculation=written", "nav ynk rerouting text_repeat=written",
            "nav ynk eta=arrival24 tx=blocked",
            "nav ynk eta=arrival24 tx=written", "nav ynk eta=remaining tx=written"), emitted)
        trace.received(other, Kind.ROUTE_ACTIVE, true, false)
        assertFalse(trace.snapshot().any { "eta=" in it || "rerouting" in it })
    }

    @Test fun eachTraceLineKeepsTheProfileThatProducedItAfterASwitch() {
        val emitted = mutableListOf<String>()
        val trace = DirectStartupTrace({ 100L }, { emitted.add(it) })
        val ynk = DirectRouteSession(7, ynkProfile = true)
        val mvite = DirectRouteSession(7, ynkProfile = false)
        trace.received(ynk, Kind.ROUTE_ACTIVE, true, false)
        trace.routeOn(maneuver = false)
        trace.speedLimit(ynk, true)
        trace.routeOff("direct_session_changed")
        trace.road(mvite, DirectStartupTrace.RoadUpdate.RECEIVED)
        assertEquals(listOf(
            "nav mvite last_cycle=observed",
            "nav ynk previous_cycle mode=COMPASS reason=session_changed age_ms=0",
            "nav mvite last_cycle lanes=received age_ms=0",
        ), trace.snapshot())
        assertEquals("nav mvite lanes=received", emitted.last())
        assertEquals("nav ynk last_speed_limit=positive age_ms=0", trace.speedLimitSnapshot())
        trace.speedLimit(mvite, false)
        assertEquals("nav mvite last_speed_limit=clear age_ms=0", trace.speedLimitSnapshot())
        trace.received(ynk, Kind.ROUTE_DISTANCE, false, false)
        assertEquals("nav ynk last_cycle=observed", trace.snapshot().first())
        assertFalse(trace.snapshot().any { "lanes=" in it })
    }

    @Test fun endedCycleHasReasonAndNewCycleNeverInheritsOldMarksOrFreeText() {
        val trace = DirectStartupTrace({ 50L }, {})
        val first = DirectRouteSession(1, ynkProfile = true)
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
        val next = DirectRouteSession(2, ynkProfile = true)
        trace.received(next, Kind.ARRIVAL_TIME, false, false)
        assertTrue(trace.snapshot().any { it.contains("previous_cycle mode=COMPASS reason=other") })
        assertFalse(trace.snapshot().any { it.contains("last_cycle mode=") || it.contains("rx=route_on") })
    }
}
