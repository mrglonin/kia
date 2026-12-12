package kia.app.navigation.domain

import kia.app.navigation.capture.NavigationSourcePolicy
import kia.app.protocol.adapter.DirectRouteSession
import org.junit.Assert.*
import org.junit.Test

class DirectDashboardLimitTest {
    private val source = NavigationSourcePolicy.SOURCE_DIRECT
    private fun sign() = DashboardRoadSpeedLimit.NONE.observe(source, 60, 1_000).onActiveDirectSign()

    @Test fun liveUpdatesKeepOnlyTheExplicitSignOnTheSameActiveRoad() {
        val sign = sign().onDirectRouteUpdate(6_000)
        assertEquals(60, sign.valueAt(16_000))
        assertEquals(60, sign.valueAt(30_999))
        assertEquals(0, sign.valueAt(31_000))
        assertEquals(0, sign.onDirectRouteUpdate(32_000).valueAt(32_000))
        assertEquals(0, sign.endDirectRoadContext().valueAt(16_000))
        // A limit sent immediately before a turn keeps only its native freshness window.
        val changedRoad = sign.endDirectRoadContext()
        assertEquals(60, changedRoad.valueAt(12_999))
        assertEquals(0, changedRoad.onDirectRouteUpdate(9_000).valueAt(13_000))
        assertEquals(0, DashboardRoadSpeedLimit.NONE.onDirectRouteUpdate(2_000).valueAt(2_000))
        assertEquals(0, sign.observe(source, 0, 5_000).onActiveDirectSign().onDirectRouteUpdate(6_000).valueAt(6_000))
    }

    @Test fun hardLimitDoesNotSlideWithPartialPacketsAndOtherSourcesKeepTheirDeadlines() {
        var sign = sign()
        for (t in 2_000L..61_000L step 1_000) sign = sign.onDirectRouteUpdate(t)
        assertEquals(60, sign.valueAt(60_999))
        assertEquals(0, sign.valueAt(61_000))
        assertEquals(0, sign.remainingMs(61_000))
        val newRealLimit = sign.observe(source, 40, 61_002).onActiveDirectSign()
        assertEquals(40, newRealLimit.valueAt(62_002))
        for (old in listOf(NavigationSourcePolicy.SOURCE_YANDEX, NavigationSourcePolicy.SOURCE_DGIS)) {
            val other = DashboardRoadSpeedLimit.NONE.observe(old, "60", 1_000)
            assertSame(other, other.onActiveDirectSign().onDirectRouteUpdate(10_000).endDirectRoadContext())
            assertEquals(60, other.valueAt(12_999))
            assertEquals(0, other.valueAt(13_000))
        }
        val inactive = DashboardRoadSpeedLimit.NONE.observe(source, 60, 1_000)
        assertEquals(0, inactive.onDirectRouteUpdate(10_000).valueAt(13_000))
    }

    @Test fun diagnosticDistinguishesMissingPositiveAndExplicitClearWithoutValue() {
        var time = 12L
        val trace = DirectStartupTrace({ time }, {})
        assertEquals("nav direct last_speed_limit=none_in_process", trace.speedLimitSnapshot())
        val session = DirectRouteSession(1, ynkProfile = true)
        trace.speedLimit(session, true)
        time += 10
        assertEquals("nav ynk last_speed_limit=positive age_ms=10", trace.speedLimitSnapshot())
        trace.speedLimit(session, false)
        assertEquals("nav ynk last_speed_limit=clear age_ms=0", trace.speedLimitSnapshot())
    }
}
