package kia.app.navigation.domain

import kia.app.navigation.capture.MviteNavigationMessage
import kia.app.navigation.capture.MviteNavigationMessage.Kind
import kia.app.protocol.adapter.MviteRouteSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MvitePendingMetricsTest {
    @Test fun initialMetricsAreAvailableOnceWhenTheRouteStarts() {
        val pending = MvitePendingMetrics()
        val session = MviteRouteSession(1L)
        val distance = metric(Kind.ROUTE_DISTANCE, distanceMeters = 10_000.0)
        val duration = metric(Kind.REMAINING_TIME, value = 34)
        val arrival = metric(Kind.ARRIVAL_TIME, text = "14:55")

        pending.keep(session, distance, 1_000L)
        pending.keep(session, duration, 1_050L)
        pending.keep(session, arrival, 1_100L)

        assertEquals(listOf(distance, duration, arrival), pending.take(session, 1_200L))
        assertTrue(pending.take(session, 1_250L).isEmpty())
    }

    @Test fun eachMetricExpiresIndependentlyAndOnlyItsLatestValueIsUsed() {
        val pending = MvitePendingMetrics()
        val session = MviteRouteSession(1L)
        val arrival = metric(Kind.ARRIVAL_TIME, text = "14:50")
        val earlierDistance = metric(Kind.ROUTE_DISTANCE, distanceMeters = 12_000.0)
        val latestDistance = metric(Kind.ROUTE_DISTANCE, distanceMeters = 10_000.0)
        val duration = metric(Kind.REMAINING_TIME, value = 34)

        pending.keep(session, arrival, 1_000L)
        pending.keep(session, earlierDistance, 1_500L)
        pending.keep(session, duration, 2_000L)
        pending.keep(session, latestDistance, 2_500L)

        assertEquals(listOf(duration, latestDistance), pending.take(session, 6_001L))
    }

    @Test fun metricsAreClearedWhenTheRouteEndsOrTheSessionChanges() {
        val pending = MvitePendingMetrics()
        val session = MviteRouteSession(1L)
        val newSession = MviteRouteSession(1L)
        val distance = metric(Kind.ROUTE_DISTANCE, distanceMeters = 10_000.0)

        pending.keep(session, distance, 1_000L)
        pending.clear()
        assertTrue(pending.take(session, 1_050L).isEmpty())

        pending.keep(session, distance, 1_100L)
        assertTrue(pending.take(newSession, 1_200L).isEmpty())
        assertTrue(pending.take(session, 1_250L).isEmpty())
    }

    private fun metric(kind: Kind, distanceMeters: Double = 0.0, value: Int = 0, text: String? = null) =
        MviteNavigationMessage(
            kind = kind,
            maneuver = null,
            distanceMeters = distanceMeters,
            text = text,
            value = value,
            active = false,
        )
}
