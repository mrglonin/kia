package kia.app.media.cluster

import kia.app.media.cluster.UartPlaybackGate.Signal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UartPlaybackGateTest {
    private val fm = "2|FM_RADIO|101.4"
    private val otherFm = "2|FM_RADIO|102.5"
    private val gate = UartPlaybackGate().apply { signal(fm, 10_000) }

    @Test fun freshPlaybackReplacesAnIsolatedStartupFrequency() {
        assertFalse(gate.yieldedToPlayer(10_500, false, 9000, false, false))
        assertFalse(gate.yieldedToPlayer(12_499, true, 11_000, true, false))
        assertTrue(gate.yieldedToPlayer(12_500, true, 11_000, true, false))
        assertEquals(Signal.CHANGED, gate.signal(fm, 12_501))
        assertFalse(gate.yieldedToPlayer(20_000, true, 11_000, true, false))
    }

    @Test fun cachedPlayingOrPausedMetadataCannotTakeOverRealRadioEvenMuchLater() {
        assertFalse(gate.yieldedToPlayer(90_000, true, 9_500, true, false))
        assertFalse(gate.yieldedToPlayer(90_000, true, 10_000, true, false))
        assertFalse(gate.yieldedToPlayer(90_000, false, 85_000, true, false))
        assertFalse(gate.yieldedToPlayer(90_000, true, 95_000, true, false))
        assertFalse(gate.yieldedToPlayer(90_000, true, 85_000, true, true))
    }

    @Test fun retuneAndTransportResetInvalidateOlderPlayback() {
        assertEquals(Signal.CHANGED, gate.signal(otherFm, 12_000))
        assertFalse(gate.yieldedToPlayer(15_000, true, 11_999, true, false))
        assertTrue(gate.yieldedToPlayer(15_000, true, 12_001, true, false))
        gate.reset()
        assertFalse(gate.yieldedToPlayer(16_000, true, 15_999, true, false))
        assertEquals(Signal.CHANGED, gate.signal(otherFm, 1_000))
    }

    @Test fun untimedPlayerNeedsAnObservedStartAndActiveAudio() {
        assertFalse(gate.yieldedToPlayer(20_000, true, 0, true, false))
        assertFalse(gate.yieldedToPlayer(21_000, false, 0, false, false))
        assertFalse(gate.yieldedToPlayer(22_000, true, 0, false, false))
        assertTrue(gate.yieldedToPlayer(23_000, true, 0, true, false))
        gate.signal(fm, 24_000)
        assertFalse(gate.yieldedToPlayer(27_000, true, 0, true, false))
    }

    @Test fun oldPositionTimeRequiresAnObservedPauseAndAudibleResume() {
        assertFalse(gate.yieldedToPlayer(11_000, false, 0, false, false))
        assertFalse(gate.yieldedToPlayer(13_000, true, 9_000, true, false))
        assertFalse(gate.yieldedToPlayer(14_000, false, 9_000, false, false))
        assertFalse(gate.yieldedToPlayer(15_000, true, 8_999, true, false))
        assertFalse(gate.yieldedToPlayer(16_000, true, 9_000, false, false))
        assertTrue(gate.yieldedToPlayer(17_000, true, 9_000, true, false))
    }

    private fun releaseDuringRepeats() {
        assertFalse(gate.yieldedToPlayer(10_100, false, 9_000, false, false))
        assertEquals(Signal.REPEATED, gate.signal(fm, 11_000))
        assertEquals(Signal.REPEATED, gate.signal(fm, 12_000))
        assertEquals(Signal.IGNORE, gate.signal(otherFm, 11_999))
        assertFalse(gate.yieldedToPlayer(12_499, true, 11_500, true, false))
        assertTrue(gate.yieldedToPlayer(12_500, true, 11_500, true, false))
        assertEquals(Signal.IGNORE, gate.signal(fm, 13_000))
        assertEquals(Signal.IGNORE, gate.signal(fm, 14_000))
    }

    @Test fun duplicatesDoNotDelayOrReclaimPlaybackButANewFrequencyWins() {
        releaseDuringRepeats()
        assertEquals(Signal.CHANGED, gate.signal(otherFm, 14_001))
        assertFalse(gate.yieldedToPlayer(18_000, true, 11_500, true, false))
    }

    @Test fun sameStationWinsAfterPlaybackEnds() {
        releaseDuringRepeats()
        gate.endPlayback()
        assertEquals(Signal.CHANGED, gate.signal(fm, 14_001))
    }

    @Test fun sameStationWinsAfterAQuietInterval() {
        releaseDuringRepeats()
        assertEquals(Signal.CHANGED, gate.signal(fm, 24_000))
        assertFalse(gate.yieldedToPlayer(27_000, true, 11_500, true, false))
    }

    @Test fun fiveSecondStatusesDoNotHoldTheTunerOverFreshPlayback() {
        assertEquals(Signal.REPEATED, gate.signal(fm, 15_000))
        assertEquals(Signal.REPEATED, gate.signal(fm, 20_000))
        assertTrue(gate.yieldedToPlayer(20_100, true, 19_900, true, false))
        for (time in 25_000L..60_000L step 5_000L) {
            assertEquals(Signal.IGNORE, gate.signal(fm, time))
        }
        gate.endPlayback()
        assertEquals(Signal.CHANGED, gate.signal(fm, 65_000))
    }

    @Test fun selectingTheSameStationAfterSilenceInvalidatesEarlierPlayback() {
        assertFalse(gate.yieldedToPlayer(11_000, false, 9_000, false, false))
        assertEquals(Signal.REPEATED, gate.signal(fm, 20_000))
        assertFalse(gate.yieldedToPlayer(23_000, true, 19_000, true, false))
        assertTrue(gate.yieldedToPlayer(23_000, true, 21_000, true, false))
    }

    @Test fun duplicatesDoNotErasePausedEvidenceOrOverrideLiveTuner() {
        assertFalse(gate.yieldedToPlayer(10_100, false, 9_000, false, false))
        assertEquals(Signal.REPEATED, gate.signal(fm, 12_000))
        assertFalse(gate.yieldedToPlayer(12_500, true, 9_000, true, true))
        assertFalse(gate.yieldedToPlayer(13_000, true, 9_000, true, false))
        assertFalse(gate.yieldedToPlayer(14_000, false, 9_000, false, false))
        assertEquals(Signal.REPEATED, gate.signal(fm, 14_100))
        assertTrue(gate.yieldedToPlayer(14_200, true, 9_000, true, false))
    }
}
