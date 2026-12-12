package kia.app.navigation.cluster

import kia.app.protocol.adapter.AdapterCommand
import kia.app.protocol.adapter.AdapterProtocol
import kia.app.protocol.adapter.AdapterTxOutcome
import kia.app.protocol.adapter.AdapterTxOutcome.BLOCKED
import kia.app.protocol.adapter.AdapterTxOutcome.QUEUED
import kia.app.protocol.adapter.AdapterTxOutcome.WRITTEN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationVisualWriterTest {
    private var now = 100L
    private var activeResult = WRITTEN
    private var visualResult = WRITTEN
    private val attempts = mutableListOf<String>()
    private val writer = NavigationVisualWriter(::write) { now }
    private val arrow = AdapterProtocol.directionToFinish(6, 120f, false)
    private val turn = AdapterCommand.loud(
        "nav maneuver", AdapterProtocol.maneuver("context_ra_turn_right", 120f, false, false, 3)
    )

    private fun write(command: AdapterCommand): AdapterTxOutcome {
        attempts += AdapterProtocol.hex(command.frame)
        return if (command.frame!![4].toInt() == AdapterProtocol.CMD_NAV_ON) activeResult else visualResult
    }

    @Test fun rejectedActivationStopsVisualAndAllowsImmediateRetry() {
        activeResult = BLOCKED
        assertEquals(BLOCKED, writer.sendManeuver(turn))
        assertEquals(BLOCKED, writer.sendFinish(arrow, false))
        assertEquals(listOf(ON, ON), attempts)

        activeResult = WRITTEN
        assertEquals(WRITTEN, writer.sendFinish(arrow, false))
        assertEquals(listOf(ON, ON, ON, ARROW), attempts)
    }

    @Test fun blockedOrQueuedArrowDoesNotCountAsWritten() {
        visualResult = BLOCKED
        assertEquals(BLOCKED, writer.sendFinish(arrow, false))
        activeResult = QUEUED
        visualResult = QUEUED
        assertEquals(QUEUED, writer.sendFinish(arrow, false))
        activeResult = WRITTEN
        visualResult = WRITTEN
        assertEquals(WRITTEN, writer.sendFinish(arrow, false))
        assertNull(writer.sendFinish(arrow, false))
        assertEquals(listOf(ON, ARROW, ON, ARROW, ON, ARROW), attempts)
    }

    @Test fun retryWindowAppliesOnlyToTheSameEncodedArrowAndCanBeForced() {
        assertEquals(WRITTEN, writer.sendFinish(arrow, false))
        now += 4999
        assertNull(writer.sendFinish(AdapterProtocol.directionToFinish(7, 121f, false), false))
        now++
        assertEquals(WRITTEN, writer.sendFinish(arrow, false))
        assertEquals(WRITTEN, writer.sendFinish(arrow, true))
        assertEquals(WRITTEN, writer.sendFinish(AdapterProtocol.directionToFinish(6, 80f, false), false))
        assertEquals(listOf(ON, ARROW, ON, ARROW, ON, ARROW, ON, NEAR), attempts)
    }

    @Test fun repeatedTurnOffAndSessionChangeEachInvalidateTheArrow() {
        assertEquals(WRITTEN, writer.sendManeuver(turn))
        assertEquals(WRITTEN, writer.sendFinish(arrow, false))
        assertEquals(WRITTEN, writer.sendManeuver(turn))
        assertEquals(WRITTEN, writer.sendFinish(arrow, false))
        assertEquals(WRITTEN, writer.sendActive(false))
        assertEquals(WRITTEN, writer.sendFinish(arrow, false))
        writer.reset()
        assertEquals(WRITTEN, writer.sendFinish(arrow, false))
        assertEquals(listOf(ON, TURN, ON, ARROW, ON, TURN, ON, ARROW, OFF, ON, ARROW, ON, ARROW), attempts)
    }

    private companion object {
        const val ON = "BB 41 A1 07 48 01 ED"
        const val OFF = "BB 41 A1 07 48 00 EC"
        const val TURN = "BB 41 A1 0E 45 0D 00 00 0C 00 78 00 30 B1"
        const val ARROW = "BB 41 A1 0E 45 02 00 00 06 00 78 00 00 70"
        const val NEAR = "BB 41 A1 0E 45 02 00 00 06 00 50 00 00 48"
    }
}
