package kia.app.protocol.adapter

/** Identifies one affirmative hardware reply. Cleared grants never become valid again. */
class MviteSubscriptionGrant internal constructor(internal val usbEpoch: Long)

/** A status belongs only to the USB session and source selection that requested it. */
internal class MviteSubscriptionProbe {
    private var epoch = 0L
    private var requestedAt = -1L
    private var nextRequestAt = 0L
    private var inspectionOnly = false
    private var awaiting = false
    private var status: Boolean? = null
    private var grant: MviteSubscriptionGrant? = null
    private var lastReplyAt = -1L

    @Synchronized
    fun begin(currentEpoch: Long, enabled: Boolean, now: Long): Boolean =
        beginRead(currentEpoch, enabled, now, false)

    /** A status-screen request may read the hardware reply, never authorize route output. */
    @Synchronized
    fun inspect(currentEpoch: Long, now: Long): Boolean = beginRead(currentEpoch, true, now, true)

    private fun beginRead(currentEpoch: Long, enabled: Boolean, now: Long, inspection: Boolean): Boolean {
        if (currentEpoch <= 0 || currentEpoch < epoch) return false
        if (currentEpoch != epoch) {
            epoch = currentEpoch
            clear()
            nextRequestAt = 0L
        }
        if (!enabled) {
            // The navigation scheduler runs even when only the status screen is observing.
            if (!inspectionOnly) clear()
            return false
        }
        if (inspection != inspectionOnly) {
            clear()
            inspectionOnly = inspection
        }
        // One successful answer per session. A lost/failed read can be retried after a quiet interval.
        if (now < nextRequestAt || (requestedAt >= 0L && (status != null || now - requestedAt < 30_000L))) return false
        requestedAt = now
        // Replies carry no request ID. Keep successive response windows on this port separate.
        nextRequestAt = now + RESPONSE_WINDOW_MS
        awaiting = true
        return true
    }

    @Synchronized
    fun clear() {
        requestedAt = -1L
        awaiting = false
        status = null
        grant = null
        lastReplyAt = -1L
    }

    @Synchronized
    fun writeFailed(requestEpoch: Long, startedAt: Long) {
        if (epoch == requestEpoch && requestedAt == startedAt) {
            awaiting = false
            status = null
            grant = null
        }
    }

    @Synchronized
    fun observe(frame: ByteArray, receivedEpoch: Long, receivedAt: Long) {
        if (receivedEpoch != epoch || requestedAt < 0 || receivedAt < requestedAt || receivedAt < lastReplyAt) return
        // Kia Navi 4.6 accepts BB A1 41 from the adapter. The outgoing query carries a zero
        // in the same byte as the incoming status, so an echo must never count as an answer.
        if (frame.size !in 7..32 ||
            frame[0] != 0xBB.toByte() || frame[1] != 0xA1.toByte() || frame[2] != 0x41.toByte() ||
            frame[3].toInt() != frame.size || frame[4].toInt() != AdapterProtocol.CMD_MVITE_SUBSCRIPTION ||
            !AdapterProtocol.validChecksum(frame)
        ) return
        val value = frame[5].toInt()
        // A denial from this adapter revokes an existing grant, even after the initial read.
        // A positive response can only open access inside the outstanding request's window.
        if (!awaiting || receivedAt >= nextRequestAt) {
            if (status != true || value == 1) return
        }
        if (value !in 0..1 && status != true) return
        lastReplyAt = receivedAt
        status = when (value) {
            0 -> false
            1 -> true
            else -> null
        }
        grant = if (status == true && !inspectionOnly) MviteSubscriptionGrant(epoch) else null
        awaiting = false
    }

    @Synchronized
    fun status(currentEpoch: Long): Boolean? = if (currentEpoch == epoch) status else null

    @Synchronized
    fun readTimedOut(currentEpoch: Long, now: Long): Boolean =
        epoch == currentEpoch && status == null && requestedAt >= 0L && now >= nextRequestAt

    @Synchronized
    fun grant(currentEpoch: Long): MviteSubscriptionGrant? = if (currentEpoch == epoch) grant else null

    @Synchronized
    fun withGrant(expected: MviteSubscriptionGrant, send: () -> AdapterTxOutcome?): AdapterTxOutcome? =
        if (grant === expected) send() else AdapterTxOutcome.BLOCKED

    companion object {
        private const val RESPONSE_WINDOW_MS = 5_000L
    }
}
