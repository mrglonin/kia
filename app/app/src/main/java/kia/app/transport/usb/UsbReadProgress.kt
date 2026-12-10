package kia.app.transport.usb

internal data class UsbReceiveState(
    val epoch: Long,
    val connectedAt: Long,
    val lastRxAt: Long,
    val readStartedUptimeMs: Long,
    val lastReadCompletedUptimeMs: Long,
    val readProgress: Long,
    val readerGeneration: Long,
) {
    /** Called under the transport lock immediately before retiring the reader. */
    fun stillWaitingForSameRead(current: UsbReceiveState?): Boolean =
        readStartedUptimeMs > 0L && this == current
}

/** Owned by UsbTransport under its lock. Protocol replies and completed port reads are distinct. */
internal class UsbReadProgress {
    private var startedAt = 0L
    private var completedAt = 0L
    private var count = 0L

    fun reset() { startedAt = 0L; completedAt = 0L; count = 0L }

    fun begin(now: Long) { startedAt = now }

    fun complete(now: Long) {
        startedAt = 0L
        completedAt = now
        count++
    }

    fun snapshot(epoch: Long, generation: Long, connectedAt: Long, lastRxAt: Long) =
        UsbReceiveState(epoch, connectedAt, lastRxAt, startedAt, completedAt, count, generation)
}
