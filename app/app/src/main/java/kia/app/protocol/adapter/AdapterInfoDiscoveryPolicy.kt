package kia.app.protocol.adapter

internal data class AdapterSessionInfo(val usbConnected: Boolean, val uid: String? = null, val firmware: String? = null, val lastRxElapsed: Long = 0L)

/** Tracks identity replies from the current USB session, independently of cached UI state. */
internal class AdapterInfoDiscoveryPolicy {
    private var connectionEpoch: Long = -1L
    private var received: Int = 0
    private var uid: String? = null
    private var firmware: String? = null

    @Synchronized
    fun snapshot(readyEpoch: Long): AdapterSessionInfo =
        if (readyEpoch > 0L && readyEpoch == connectionEpoch)
            AdapterSessionInfo(true, uid, firmware)
        else AdapterSessionInfo(readyEpoch > 0L)

    @kotlin.jvm.Synchronized
    fun missingRequests(epoch: Long): Int {
        if (!useEpoch(epoch)) return 0
        return (AdapterInfoDiscoveryPolicy.REQUEST_UID or
            AdapterInfoDiscoveryPolicy.REQUEST_VERSION) and received.inv()
    }

    @kotlin.jvm.Synchronized
    fun invalidate() {
        uid = null
        firmware = null
        received = 0
    }

    /** Frames arrive after the USB parser has checked their envelope and checksum. */
    @kotlin.jvm.Synchronized
    fun observeReply(frame: ByteArray?, epoch: Long) {
        if (
            frame == null ||
                frame.size < 6 ||
                (frame.get(4).toInt() and 0xff) != AdapterProtocol.CMD_VERSION
        )
            return
        val length: Int = frame.get(3).toInt() and 0xff
        val reply: Int =
            if (length == 18 && frame.size >= 18) AdapterInfoDiscoveryPolicy.REQUEST_UID
            else if (length == 10 && frame.size >= 10) AdapterInfoDiscoveryPolicy.REQUEST_VERSION
            else 0
        if (reply == 0 || !useEpoch(epoch)) return
        if (reply == REQUEST_UID) uid = decodeUid(frame)
        else firmware = decodeFirmware(frame)
        received = received or reply
    }

    private fun useEpoch(epoch: Long): Boolean {
        // Epochs only advance in UsbTransport. A late callback from the old reader must not
        // satisfy discovery for the newly opened port, or roll the discovery state backwards.
        if (epoch <= 0L || epoch < connectionEpoch) return false
        if (epoch != connectionEpoch) {
            connectionEpoch = epoch
            invalidate()
        }
        return true
    }

    companion object {
        // The USB stream parser verifies packet framing and checksum before routing either reply.
        fun decodeUid(frame: ByteArray): String = (5..16).joinToString("") { hex(frame[it]) }

        fun decodeFirmware(frame: ByteArray): String {
            val prefix = if ((frame[5].toInt() and 0xff) == 0xAA) "BASE " else ""
            val family = if ((frame[6].toInt() and 0xff) == 0x35) "2CAN35" else "CAN"
            return "$prefix$family ${hex(frame[7])}.${hex(frame[8])}"
        }

        private fun hex(b: Byte): String = (b.toInt() and 255).toString(16).uppercase().padStart(2, '0')

        const val REQUEST_UID: Int = 1
        const val REQUEST_VERSION: Int = 2
    }
}
