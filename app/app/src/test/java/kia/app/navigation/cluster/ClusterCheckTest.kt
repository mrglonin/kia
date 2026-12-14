package kia.app.navigation.cluster

import kia.app.protocol.adapter.AdapterCommand
import kia.app.protocol.adapter.AdapterProtocol
import kia.app.protocol.adapter.AdapterTxOutcome
import kia.app.protocol.adapter.AdapterTxOutcome.*
import org.junit.Assert.*
import org.junit.Test

class ClusterCheckTest {
    private var now = 11000L
    private var owner = true
    private var allowed = true
    private val writes = mutableListOf<AdapterCommand>()
    private var reject = -1
    private var failure = BLOCKED
    private val run = CheckRun({ writes += it; if (writes.size == reject) failure else WRITTEN },
        { allowed }, { owner }, { now })

    @Test fun onlyFixedNavigationFramesAndControlMatchesNormalTbt() {
        assertEquals(29, ClusterCheck.entries.size)
        assertArrayEquals(AdapterProtocol.maneuver("context_ra_turn_right", 200f, false, true, 5),
            ClusterCheck.RIGHT.visual().frame)
        assertArrayEquals(AdapterProtocol.maneuver("context_ra_forward", 200f, false, true, 5),
            ClusterCheck.STRAIGHT.visual().frame)
        ClusterCheck.entries.forEach { check ->
            writes.clear()
            assertTrue(run.start(check))
            assertArrayEquals(AdapterProtocol.navOn(true), writes.first().frame)
            assertEquals(AdapterProtocol.CMD_MANEUVER, writes[1].frame!![4].toInt())
            assertTrue(run.stop())
            assertArrayEquals(AdapterProtocol.navOn(false), writes.last().frame)
            assertEquals(if (check.caption == null) 3 else 5, writes.size)
            if (check.caption != null) {
                assertArrayEquals(AdapterProtocol.navText(check.caption), writes[2].frame)
                assertArrayEquals(AdapterProtocol.navText(""), writes[3].frame)
            }
            assertTrue(writes.all { !it.firmwareUpdate && AdapterProtocol.validChecksum(it.frame) })
        }
    }

    @Test fun realRouteOrNewPortNeverReceivesOldCleanup() {
        assertTrue(run.start(ClusterCheck.NEXT))
        owner = false
        assertTrue(run.stop())
        assertEquals(3, writes.size)
    }

    @Test fun parkedCheckAndTimeoutWithNoRepeat() {
        allowed = false
        assertFalse(run.start(ClusterCheck.IN_L))
        assertTrue(writes.isEmpty())
        allowed = true
        assertTrue(run.start(ClusterCheck.IN_L))
        assertFalse(run.start(ClusterCheck.IN_R))
        now += 4999
        assertEquals(1L, run.remaining)
        now += 1
        assertEquals(0L, run.remaining)
        assertTrue(run.stop())
        assertTrue(run.stop())
        assertEquals(3, writes.size)
    }

    @Test fun activationMustCompleteAndPartialDisplaysAreCleared() {
        reject = 1
        failure = QUEUED
        assertFalse(run.start(ClusterCheck.LANES))
        assertEquals(1, writes.size)
        writes.clear()
        failure = BLOCKED
        reject = 2
        assertFalse(run.start(ClusterCheck.LANES))
        assertArrayEquals(AdapterProtocol.navOn(false), writes.last().frame)
        assertEquals(3, writes.size)
        writes.clear()
        reject = 3
        assertFalse(run.start(ClusterCheck.LIGHT))
        assertArrayEquals(AdapterProtocol.navOn(false), writes.last().frame)
    }

    @Test fun motionOrLossOfFixStopsOnlyOwnSample() {
        assertTrue(run.start(ClusterCheck.LANES))
        allowed = false
        assertTrue(run.stop())
        assertArrayEquals(AdapterProtocol.navText(""), writes[3].frame)
        assertArrayEquals(AdapterProtocol.navOn(false), writes[4].frame)
        assertFalse(run.start(ClusterCheck.LANES))
    }

    @Test fun onlyManualMarksInBoundedReports() {
        assertTrue(ClusterChecks.report(emptyMap()).isEmpty())
        val rows = ClusterChecks.report(ClusterCheck.entries.associateWith { CheckResult.OTHER })
        assertTrue(rows.size <= 6)
        assertTrue(rows.all { it.length <= 150 })
        assertEquals(ClusterCheck.entries.size, rows.sumOf { row -> row.count { it == '=' } })
        assertEquals(listOf("nav display v1 RIGHT=MATCH LIGHT=EMPTY"),
            ClusterChecks.report(mapOf(ClusterCheck.RIGHT to CheckResult.MATCH, ClusterCheck.LIGHT to CheckResult.EMPTY)))
    }
}
