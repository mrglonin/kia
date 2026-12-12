package kia.app.navigation.domain

import kia.app.navigation.capture.DirectNavigationUpdate
import kia.app.navigation.capture.DirectRoadHint
import kia.app.protocol.adapter.DirectRouteSession
import org.junit.Assert.*
import org.junit.Test

class DirectPendingRoadTest {
    private val queue = DirectPendingRoad()
    private val adapter = DirectRouteSession(1, ynkProfile = true)
    private val lanes = DirectNavigationUpdate("Полосы", "Прямо, направо",
        road = DirectRoadHint(true, false, true, 150), replaceRoad = true)

    @Test fun lanesBeforeMainAreAppliedOnceOnlyAtTheMatchingIntersection() {
        queue.update(adapter, lanes, 100)
        assertNull(queue.take(adapter, 0f, 200) { true }) // No maneuver yet.
        assertNull(queue.take(adapter, 30f, 250) { true }) // Still receiving the previous turn.
        assertNull(queue.take(adapter, 150f, 300) { false }) // Similar distance but wrong direction.
        assertSame(lanes, queue.take(adapter, 145f, 500) { true })
        assertNull(queue.take(adapter, 145f, 600) { true })
    }

    @Test fun expiredOlderClearedOrDifferentSessionGeometryIsNeverReplayed() {
        queue.update(adapter, lanes, 0)
        assertNull(queue.take(adapter, 150f, 5_001) { true })
        queue.update(adapter, lanes, 6_000)
        queue.update(adapter, DirectNavigationUpdate("Полосы", "нет", replaceRoad = true), 6_001)
        assertNull(queue.take(adapter, 150f, 6_002) { true })
        queue.update(adapter, lanes, 6_003)
        assertNull(queue.take(DirectRouteSession(2, ynkProfile = true), 150f, 6_004) { true })
        queue.update(adapter, lanes, 6_005)
        queue.clear() // Explicit route end or source reset.
        assertNull(queue.take(adapter, 150f, 6_006) { true })
        queue.update(adapter, lanes, 6_010)
        val latest = lanes.copy(road = DirectRoadHint(false, true, true, 150))
        queue.update(adapter, latest, 6_011)
        queue.update(adapter, DirectNavigationUpdate("Скорость", "0", speedKmh=0), 6_012)
        assertSame(latest, queue.take(adapter, 143f, 6_015) { true })
    }
}
