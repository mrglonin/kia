package kia.app.diagnostics

import kia.app.transport.usb.UsbReceiveState

/** RX can legitimately be quiet. Only a single driver read stuck while awake warrants reopening. */
internal class UsbConnectionHealthPolicy {
    enum class Action { FIRMWARE, CONNECT, POLL, PROBE_VERSION, REOPEN_READER }
    private var epoch = -1L
    private var lastVersionProbeAt = -1L
    fun decide(port: UsbReceiveState?, now: Long, uptime: Long, firmware: Boolean): Action {
        if (firmware || port == null) {
            epoch = -1L
            return if (firmware) Action.FIRMWARE else Action.CONNECT
        }
        if (port.epoch != epoch) {
            epoch = port.epoch
            lastVersionProbeAt = -1L
        }
        // Both times exclude device sleep. Busy processing between reads is not a driver hang.
        if (port.readStartedUptimeMs > 0L && uptime - port.readStartedUptimeMs >= STUCK_READ_MS) {
            return Action.REOPEN_READER
        }
        val lastActivity = if (port.lastRxAt > 0L) port.lastRxAt else port.connectedAt
        val quietThreshold = if (port.lastRxAt > 0L) QUIET_RX_MS else STARTUP_GRACE_MS
        if (lastActivity > 0L && now - lastActivity >= quietThreshold &&
            (lastVersionProbeAt < 0L || now - lastVersionProbeAt >= VERSION_PROBE_INTERVAL_MS)) {
            lastVersionProbeAt = now
            return Action.PROBE_VERSION
        }
        return Action.POLL
    }

    private companion object {
        const val STUCK_READ_MS = 20_000L
        const val STARTUP_GRACE_MS = 20_000L
        const val QUIET_RX_MS = 15_000L
        const val VERSION_PROBE_INTERVAL_MS = 30_000L
    }
}
