package kia.app.navigation.cluster

import kia.app.navigation.capture.YnkTbtIcon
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

    @Test fun samplesKeepExistingMarksAndSeparateNewChecks() {
        val (added, previous) = ClusterCheck.entries.filterNot { it.normal }.partition { it.group.release == 424 }
        assertEquals(21, added.size)
        // Persisted preferences use these exact identifiers, including LANES from Kia 423.
        assertEquals(
            "RIGHT STRAIGHT FORK_L FORK_R IN_L IN_C IN_R OUT_L OUT_C OUT_R OVER_L OVER_R " +
                "SIDE_OVER_L SIDE_OVER_R UNDER_L UNDER_R SIDE_UNDER_L SIDE_UNDER_R CIRCLE_R " +
                "CIRCLE_FR CIRCLE_F CIRCLE_FL CIRCLE_L TOLL REST LANES NEXT LIGHT CAMERA",
            previous.joinToString(" ") { it.name },
        )
        assertTrue(CheckGroup.entries.all { group -> ClusterCheck.entries.any { it.group == group } })
        val glyphs = ClusterCheck.entries.filter { !it.normal && it.caption == null }
        assertEquals(43, glyphs.size)
        assertEquals(glyphs.size, glyphs.distinctBy { it.icon }.size)
        assertEquals(listOf(0xAC, 0xAE, 0xAD, 0x72, 0x71),
            added.filter { it.group == CheckGroup.HIGHWAY }.map { it.icon })
    }

    @Test fun liveYnkGlyphsMatchThe423ParkingExamples() {
        val tested = ClusterCheck.entries.filter {
            it.group.release == 423 && it.group != CheckGroup.CONTROL && it.caption == null
        }
        assertEquals(23, tested.size)
        assertEquals(tested.associate { it.name to it.icon }, YnkTbtIcon.entries.associate { it.name to it.glyph })
    }

    @Test fun laneExamplesUseOnlyOrdinaryTurnArrowsAndUntruncatedText() {
        val lanes = ClusterCheck.entries.filter { it.group == CheckGroup.LANES }
        assertEquals(listOf(0x43, 0x41, 0x41), lanes.map { it.icon })
        assertEquals(listOf("Правая из 3 полос", "Средняя из 3 полос", "Полосы 2,3 из 4 слева"),
            lanes.map { it.caption })
        lanes.forEach {
            val frame = requireNotNull(AdapterProtocol.navText(it.caption))
            assertEquals(it.caption, String(frame, 6, frame.size - 7, Charsets.UTF_16LE))
        }
    }

    @Test fun onlyFixedNavigationFramesAndControlMatchesNormalTbt() {
        assertArrayEquals(AdapterProtocol.maneuver("context_ra_turn_right", 200f, false, true, 5),
            ClusterCheck.RIGHT.visual().frame)
        assertArrayEquals(AdapterProtocol.maneuver("context_ra_forward", 200f, false, true, 5),
            ClusterCheck.STRAIGHT.visual().frame)
        ClusterCheck.entries.filterNot { it.normal }.forEach { check ->
            writes.clear()
            assertTrue(run.start(check))
            assertArrayEquals(AdapterProtocol.navOn(true), writes.first().frame)
            val arrow = requireNotNull(writes[1].frame)
            assertEquals(AdapterProtocol.CMD_MANEUVER, arrow[4].toInt())
            assertEquals(requireNotNull(check.icon), arrow[5].toInt() and 255)
            assertArrayEquals(ByteArray(3), arrow.copyOfRange(6, 9))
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

    @Test fun normalExamplesOnlySendNamedVisualsTextAndTripFields() {
        val normal = ClusterCheck.entries.filter { it.normal }
        assertEquals(82, ClusterCheck.entries.size)
        assertEquals(listOf(5, 4, 8, 5, 4, 6), normal.groupingBy { it.group }.eachCount().values.toList())
        assertEquals(ClusterCheck.entries.filter { it.group.release == 425 }, normal)
        assertEquals(listOf("[←] ↑ ↑", "↑ [↑] →", "← [↑] [↑] →", "1 [2] [3] 4", "↑ [↗]",
            "Затем ← 80 м", "→ 120 м | ← 80 м", "Затем ↶ 120 м", "Затем направо 80 м",
            "● Красный 15 с", "⚠ Камера 300 м", "Перестроение маршрута"), normal.mapNotNull { it.caption })
        for (item in normal) {
            writes.clear()
            assertTrue(item.name, run.start(item))
            assertEquals(5000L, run.remaining)
            assertTrue(run.stop())
            val frames = writes.map { requireNotNull(it.frame) }
            assertTrue(writes.all { !it.firmwareUpdate && AdapterProtocol.validChecksum(it.frame) })
            assertArrayEquals(AdapterProtocol.navOn(true), frames.first())
            assertArrayEquals(AdapterProtocol.navOn(false), frames.last())
            val commands = frames.map { it[4].toInt() }
            when {
                item.clock != null -> {
                    assertEquals(listOf(0x48, 0x45, 0x47, 0x49, 0x48), commands)
                    assertArrayEquals(byteArrayOf(0, 8, 7, 1), frames[2].copyOfRange(6, 10))
                    val time = if (item == ClusterCheck.CLOCK_PM) byteArrayOf(18, 45) else byteArrayOf(0, 25)
                    assertArrayEquals(time, frames[3].copyOfRange(5, 7))
                }
                item.caption != null -> {
                    assertEquals(listOf(0x48, 0x45, 0x4A, 0x4A, 0x48), commands)
                    assertEquals(item.caption, String(frames[2], 6, frames[2].size - 7, Charsets.UTF_16LE))
                    assertArrayEquals(AdapterProtocol.navText(""), frames[3])
                }
                else -> assertEquals(listOf(0x48, 0x45, 0x48), commands)
            }
        }
    }

    @Test fun normalRoadsRingsAndScaleAreDistinct() {
        fun fields(item: ClusterCheck) = requireNotNull(item.visual().frame).map { it.toInt() and 255 }
        assertEquals(listOf(0x0D, 8, 1, 0x24), fields(ClusterCheck.ROAD_L).subList(5, 9))
        assertEquals(listOf(0x0D, 0, 0x11, 0x0C), fields(ClusterCheck.ROAD_R).subList(5, 9))
        val rings = ClusterCheck.entries.filter { it.group == CheckGroup.RINGS }.map { fields(it).subList(5, 9) }
        assertEquals(listOf(0xFF, 0x0C, 0, 0x24, 0x18).map { listOf(0x20, 8, 0x11, it) }, rings)
        val bars = listOf(ClusterCheck.SCALE_0, ClusterCheck.SCALE_5, ClusterCheck.SCALE_9).map(::fields)
        assertTrue(bars.all { it.subList(9, 11) == listOf(0, 250) })
        assertEquals(listOf(0, 80, 144), bars.map { it[12] })
        val km = fields(ClusterCheck.SCALE_KM)
        assertEquals(16, km[11])
        assertEquals(9, km[12] and 15)
    }

    @Test fun interruptedClockClearsOnlyTheOriginalDisplay() {
        for (slot in 3..4) {
            writes.clear()
            reject = slot
            assertFalse(run.start(ClusterCheck.CLOCK_00))
            assertEquals(slot + 1, writes.size)
            assertArrayEquals(AdapterProtocol.navOn(false), writes.last().frame)
        }
        writes.clear()
        val interrupted = CheckRun({ writes += it; if (writes.size == 2) owner = false; WRITTEN },
            { allowed && owner }, { owner }, { now })
        assertFalse(interrupted.start(ClusterCheck.CLOCK_PM))
        assertEquals(2, writes.size)
        assertTrue(interrupted.stop())
        assertEquals(2, writes.size)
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
        assertEquals(17, rows.size)
        assertTrue(rows.all { it.length <= 150 })
        assertEquals(ClusterCheck.entries.size, rows.sumOf { row -> row.count { it == '=' } })
        assertEquals(listOf("nav display v1 RIGHT=MATCH LIGHT=EMPTY"),
            ClusterChecks.report(mapOf(ClusterCheck.RIGHT to CheckResult.MATCH, ClusterCheck.LIGHT to CheckResult.EMPTY)))
    }
}
