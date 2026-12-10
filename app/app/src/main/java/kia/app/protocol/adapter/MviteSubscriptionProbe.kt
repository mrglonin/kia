package kia.app.protocol.adapter

/** Identifies one affirmative hardware reply. Cleared grants never become valid again. */
class MviteSubscriptionGrant internal constructor(internal val usbEpoch: Long)

/** A grant belongs to this USB session, even when the adapter's approval was saved earlier. */
internal class MviteSubscriptionProbe(
    private val hasRememberedLicense: (String) -> Boolean = { false },
    private val rememberLicense: (String, Boolean) -> Unit = { _, _ -> },
) {
    private var epoch = 0L
    private var adapterUid: String? = null
    private var requestedAt = -1L
    private var nextRequestAt = 0L
    private var inspectionOnly = false
    private var awaiting = false
    private var status: Boolean? = null
    private var grant: MviteSubscriptionGrant? = null
    private var lastReplyAt = -1L

    @Synchronized
    @JvmOverloads
    fun begin(currentEpoch: Long, enabled: Boolean, now: Long, uid: String? = null): Boolean =
        beginRead(currentEpoch, enabled, now, false, uid)

    /** A status-screen request may read the hardware reply, never authorize route output. */
    @Synchronized
    @JvmOverloads
    fun inspect(currentEpoch: Long, now: Long, uid: String? = null): Boolean =
        beginRead(currentEpoch, true, now, true, uid)

    private fun beginRead(currentEpoch: Long, enabled: Boolean, now: Long, inspection: Boolean, uid: String?): Boolean {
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
        val liveUid = uid?.takeIf { HARDWARE_UID.matches(it) && it != ZERO_UID && it != ERASED_UID }
        if (liveUid != adapterUid) {
            if (adapterUid != null) clear()
            adapterUid = liveUid
            // The identity reply may arrive after the license reply on the same USB connection.
            if (liveUid != null) status?.let { rememberLicense(liveUid, it) }
        }
        if (status == null && liveUid != null && hasRememberedLicense(liveUid)) {
            awaiting = false
            status = true
            grant = if (inspectionOnly) null else MviteSubscriptionGrant(epoch)
        }
        if (status != null || now < nextRequestAt || (requestedAt >= 0L && now - requestedAt < 30_000L)) return false
        requestedAt = now
        // Replies carry no request ID. Keep successive response windows on this port separate.
        nextRequestAt = now + RESPONSE_WINDOW_MS
        awaiting = true
        return true
    }

    @Synchronized
    fun clear() {
        adapterUid = null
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
        if (receivedEpoch != epoch || (requestedAt < 0 && status != true) ||
            receivedAt < requestedAt || receivedAt < lastReplyAt) return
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
        adapterUid?.let { rememberLicense(it, status == true) }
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
        private val HARDWARE_UID = Regex("[0-9A-F]{24}")
        private val ZERO_UID = "0".repeat(24)
        private val ERASED_UID = "F".repeat(24)
    }
}
