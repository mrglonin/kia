package kia.app.transport.usb

import org.junit.Assert.*
import org.junit.Test

class UsbReadProgressTest {
    private val reader = UsbReadProgress()
    private fun state(epoch: Long = 8, generation: Long = 23, rx: Long = 0) =
        reader.snapshot(epoch, generation, 500L, rx)

    @Test fun zeroByteTimeoutsWithNoProtocolTrafficAreStillReaderProgress() {
        repeat(50) {
            reader.begin(1000L + it * 500)
            val pending = state()
            reader.complete(1500L + it * 500)
            val completed = state()
            assertEquals(0L, completed.lastRxAt)
            assertEquals(0L, completed.readStartedUptimeMs)
            assertEquals(1500L + it * 500, completed.lastReadCompletedUptimeMs)
            assertEquals(it + 1L, completed.readProgress)
            assertFalse(pending.stillWaitingForSameRead(completed))
            assertFalse(completed.stillWaitingForSameRead(completed))
        }
    }

    @Test fun onlyTheSamePendingNativeReadCanBeRetired() {
        reader.begin(1000L)
        val observed = state()
        assertTrue(observed.stillWaitingForSameRead(state()))
        assertFalse(observed.stillWaitingForSameRead(null))
        assertFalse(observed.stillWaitingForSameRead(state(generation = 24)))
        assertFalse(observed.stillWaitingForSameRead(state(epoch = 9)))
        assertFalse(observed.stillWaitingForSameRead(state(rx = 1000L)))
        // A complete read and a new read during the same uptime millisecond still cancel the decision.
        reader.complete(1000L)
        reader.begin(1000L)
        assertFalse(observed.stillWaitingForSameRead(state()))
        reader.reset()
        assertEquals(0L, state().readProgress)
        assertEquals(0L, state().readStartedUptimeMs)
        assertEquals(0L, state().lastReadCompletedUptimeMs)
    }
}
