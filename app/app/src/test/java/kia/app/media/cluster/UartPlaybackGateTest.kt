package kia.app.media.cluster

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UartPlaybackGateTest {
    private val gate = UartPlaybackGate().apply { signal(10_000) }

    @Test fun freshPlaybackReplacesAnIsolatedStartupFrequency() {
        assertFalse(gate.yieldedToPlayer(10_500, false, 9000, false, false))
        assertFalse(gate.yieldedToPlayer(12_499, true, 11_000, true, false))
        assertTrue(gate.yieldedToPlayer(12_500, true, 11_000, true, false))
    }

    @Test fun cachedPlayingOrPausedMetadataCannotTakeOverRealRadioEvenMuchLater() {
        assertFalse(gate.yieldedToPlayer(90_000, true, 9_500, true, false))
        assertFalse(gate.yieldedToPlayer(90_000, true, 10_000, true, false))
        assertFalse(gate.yieldedToPlayer(90_000, false, 85_000, true, false))
        assertFalse(gate.yieldedToPlayer(90_000, true, 95_000, true, false))
        assertFalse(gate.yieldedToPlayer(90_000, true, 85_000, true, true))
    }

    @Test fun repeatedFmAndTransportResetInvalidateOlderPlayback() {
        gate.signal(12_000)
        assertFalse(gate.yieldedToPlayer(15_000, true, 11_999, true, false))
        assertTrue(gate.yieldedToPlayer(15_000, true, 12_001, true, false))
        gate.reset()
        assertFalse(gate.yieldedToPlayer(16_000, true, 15_999, true, false))
    }

    @Test fun untimedPlayerNeedsAnObservedStartAndActiveAudio() {
        assertFalse(gate.yieldedToPlayer(20_000, true, 0, true, false))
        assertFalse(gate.yieldedToPlayer(21_000, false, 0, false, false))
        assertFalse(gate.yieldedToPlayer(22_000, true, 0, false, false))
        assertTrue(gate.yieldedToPlayer(23_000, true, 0, true, false))
        gate.signal(24_000)
        assertFalse(gate.yieldedToPlayer(27_000, true, 0, true, false))
    }
}
