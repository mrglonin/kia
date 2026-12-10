package kia.app.navigation.domain

import kia.app.navigation.capture.MviteNavigationMessage
import kia.app.navigation.capture.MviteNavigationMessage.Kind
import kia.app.protocol.adapter.MviteReconnectStatus
import kia.app.protocol.adapter.MviteRouteSession
import org.junit.Assert.*
import org.junit.Test

class MviteReconnectRouteTest {
    private val route = MviteReconnectRoute()
    private val origin = MviteRouteSession(1L)
    private val candidate = MviteRouteSession(2L)
    private val metrics = MvitePendingMetrics()
    private val distance = MviteNavigationMessage(Kind.ROUTE_DISTANCE, null, 10_000.0, null, 0, false)
    private fun ready(status: MviteReconnectStatus, now: Long, current: MviteRouteSession = candidate) =
        route.canResume(current, metrics, now) { old, new ->
            assertSame(origin, old)
            assertSame(current, new)
            status
        }

    @Test fun activeRouteCanResumeOnTheFirstMetricEven34SecondsAfterWatchdogReopen() {
        metrics.keep(origin, distance, 0L)
        route.suspended(origin, MviteReconnectStatus.WAITING)
        assertFalse(ready(MviteReconnectStatus.SAME_ADAPTER, 3_000L))
        assertFalse(ready(MviteReconnectStatus.SAME_ADAPTER, 33_999L))
        metrics.keep(candidate, distance.copy(distanceMeters = 8000.0), 34_000L)
        assertTrue(ready(MviteReconnectStatus.SAME_ADAPTER, 34_000L))
        val replay = metrics.take(candidate, 34_000L)
        assertEquals(listOf(8000.0), replay.map { it.distanceMeters })
        route.cancel()
        metrics.keep(candidate, distance, 34_100L)
        assertFalse(ready(MviteReconnectStatus.SAME_ADAPTER, 34_100L))
    }

    @Test fun waitsForUidWhenMetricComesFirstAndNeverUsesAnExpiredMetric() {
        route.suspended(origin, MviteReconnectStatus.WAITING)
        metrics.keep(candidate, distance, 200L)
        assertFalse(ready(MviteReconnectStatus.WAITING, 200L))
        assertTrue(ready(MviteReconnectStatus.SAME_ADAPTER, 950L))
        assertFalse(ready(MviteReconnectStatus.SAME_ADAPTER, 5_201L))
    }

    @Test fun twoWatchdogReopensRequireFreshEvidenceInTheFinalSession() {
        route.suspended(origin, MviteReconnectStatus.WAITING)
        val third = MviteRouteSession(3)
        metrics.keep(candidate, distance, 56_900L)
        assertFalse(ready(MviteReconnectStatus.WAITING, 57_000L))
        assertFalse(ready(MviteReconnectStatus.SAME_ADAPTER, 57_500L, third))
        metrics.keep(third, distance.copy(kind = Kind.ARRIVAL_TIME, text = "14:50"), 59_000L)
        assertTrue(ready(MviteReconnectStatus.SAME_ADAPTER, 59_000L, third))
    }

    @Test fun ordinaryReopenAndExplicitCancellationDoNotAuthorizePassiveActivation() {
        metrics.keep(candidate, distance, 500L)
        route.suspended(origin, MviteReconnectStatus.NONE)
        assertFalse(ready(MviteReconnectStatus.SAME_ADAPTER, 500L))
        route.suspended(origin, MviteReconnectStatus.WAITING)
        route.cancel()
        assertFalse(ready(MviteReconnectStatus.SAME_ADAPTER, 500L))
        route.suspended(origin, MviteReconnectStatus.WAITING)
        assertFalse(ready(MviteReconnectStatus.NONE, 500L))
        assertFalse(ready(MviteReconnectStatus.SAME_ADAPTER, 500L))
    }

    @Test fun offlineMetricsZeroRemainingDistanceAndAmbientFieldsAreNotRouteEvidence() {
        route.suspended(origin, MviteReconnectStatus.WAITING)
        val offline = MviteRouteSession(0)
        metrics.keep(offline, distance, 0L)
        assertFalse(ready(MviteReconnectStatus.WAITING, 600L, offline))
        metrics.keep(candidate, distance.copy(distanceMeters = 0.0), 1_000L)
        metrics.keep(candidate, distance.copy(kind = Kind.REMAINING_TIME, value = 0), 1_100L)
        metrics.keep(candidate, distance.copy(kind = Kind.SPEED_LIMIT, value = 60), 1_200L)
        assertFalse(ready(MviteReconnectStatus.SAME_ADAPTER, 1_200L))
        metrics.keep(candidate, distance.copy(kind = Kind.REMAINING_TIME, value = 10), 1_500L)
        assertTrue(ready(MviteReconnectStatus.SAME_ADAPTER, 1_500L))
    }
}
