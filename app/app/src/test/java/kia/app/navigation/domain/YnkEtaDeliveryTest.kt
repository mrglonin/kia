package kia.app.navigation.domain

import kia.app.navigation.domain.YnkEtaDelivery.Clock
import kia.app.navigation.domain.YnkEtaDelivery.Distance
import kia.app.navigation.domain.YnkEtaDelivery.Result.*
import org.junit.Assert.*
import org.junit.Test

class YnkEtaDeliveryTest {
    private val delivery = YnkEtaDelivery()
    private val before = Distance(8.7f, true)
    private val after = Distance(8.6f, true)
    private val old = Clock(18, 35, false)
    private val fresh = Clock(18, 36, false)
    private val writes = mutableListOf<Any>()

    private fun update(
        d: Distance? = after, t: Clock? = fresh, distanceEvent: Boolean = false,
        timer: Boolean = false, refuse: Any? = null,
    ) = delivery.update(d, t, distanceEvent, timer,
        { writes.add(it); it != refuse }, { writes.add(it); it != refuse })

    private fun start() {
        assertEquals(CLOCK, update(before, old))
        assertEquals(listOf(before, old), writes)
        writes.clear()
    }

    @Test fun burstWaitsThroughDurationAndPublishesOneCurrentArrival() {
        start()
        assertEquals(WAIT, update(t = old, distanceEvent = true))
        assertEquals(UNCHANGED, update(t = old))
        assertTrue(writes.isEmpty())
        assertEquals(CLOCK, update())
        assertEquals(listOf(after, fresh), writes)
        assertEquals(UNCHANGED, update(distanceEvent = true))
        assertFalse(delivery.collecting)
    }

    @Test fun remainingIsIndependentEvenWhenTheDigitsAreIdentical() {
        start()
        val duration = old.copy(remaining = true)
        assertEquals(CLOCK, update(before, duration))
        assertEquals(listOf(before, duration), writes)
        writes.clear()
        assertEquals(WAIT, update(t = duration, distanceEvent = true))
        val shorter = duration.copy(minute = 34)
        assertEquals(CLOCK, update(t = shorter))
        assertEquals(listOf(after, shorter), writes)
    }

    @Test fun subsequentDistancesCannotPushBackTheFirstDeadline() {
        start()
        assertEquals(WAIT, update(t = old, distanceEvent = true))
        val latest = Distance(8.4f, true)
        repeat(20) { assertEquals(UNCHANGED, update(latest, old, distanceEvent = true)) }
        assertEquals(CLOCK, update(latest, old, timer = true))
        assertEquals(listOf(latest, old), writes)
        assertFalse(delivery.collecting)
    }

    @Test fun distanceCanStandAloneUntilTheSelectedFieldArrives() {
        assertEquals(WAIT, update(t = null, distanceEvent = true))
        assertEquals(DISTANCE_ONLY, update(t = null, timer = true))
        assertEquals(listOf(after), writes)
        assertEquals(UNCHANGED, update(t = null))
        assertEquals(CLOCK, update())
        assertEquals(listOf(after, after, fresh), writes)
    }

    @Test fun lostDistanceSuppressesOrphanTimeAndRetryWritesBothFields() {
        start()
        assertEquals(RETRY, update(refuse = after))
        assertEquals(listOf(after), writes)
        assertEquals(old, delivery.sentClock)
        writes.clear()
        assertEquals(CLOCK, update(timer = true))
        assertEquals(listOf(after, fresh), writes)
    }

    @Test fun failedTimeIsNotRememberedAndReplaysTheCompletePair() {
        start()
        assertEquals(RETRY, update(refuse = fresh))
        assertEquals(old, delivery.sentClock)
        writes.clear()
        assertEquals(CLOCK, update())
        assertEquals(listOf(after, fresh), writes)
    }

    @Test fun aNewTripOrPortNeverInheritsAPendingClock() {
        start()
        assertEquals(WAIT, update(t = old, distanceEvent = true))
        delivery.reset()
        assertNull(delivery.sentClock)
        assertFalse(delivery.collecting)
        assertEquals(UNCHANGED, update(null, null, timer = true))
        assertTrue(writes.isEmpty())
        val midnight = Clock(0, 0, false)
        assertEquals(CLOCK, update(null, midnight))
        assertEquals(listOf(midnight), writes)
    }

    @Test fun modeWithoutTimeDoesNotSubstituteThePreviousMode() {
        start()
        assertEquals(UNCHANGED, update(before, null))
        assertNull(delivery.sentClock)
        assertTrue(writes.isEmpty())
        assertEquals(CLOCK, update(before, old))
        assertEquals(listOf(before, old), writes)
    }

    @Test fun timerRepeatsWithoutInputAndNoNewEventFloodsThePort() {
        start()
        repeat(12) { assertEquals(UNCHANGED, update(before, old)) }
        assertEquals(CLOCK, update(before, old, timer = true))
        assertEquals(listOf(before, old), writes)
    }
}
