package kia.app.navigation.cluster

import kia.app.protocol.adapter.AdapterCommand
import kia.app.protocol.adapter.AdapterProtocol
import kia.app.protocol.adapter.AdapterTxOutcome

/** A 0x45 visual requires 0x48 ON first. Only a completed write can suppress the next arrow. */
internal class NavigationVisualWriter(
    private val send: (AdapterCommand) -> AdapterTxOutcome?,
    private val elapsedMs: () -> Long,
) {
    private var lastFinishKey: String? = null
    private var lastFinishAt = 0L

    fun reset() {
        lastFinishKey = null
        lastFinishAt = 0L
    }

    fun sendActive(active: Boolean): AdapterTxOutcome {
        val label = if (active) "nav active on" else "nav active off"
        val outcome = send(AdapterCommand.loud(label, AdapterProtocol.navOn(active))) ?: AdapterTxOutcome.BLOCKED
        if (!active || outcome != AdapterTxOutcome.WRITTEN) reset()
        return outcome
    }

    fun sendManeuver(command: AdapterCommand): AdapterTxOutcome {
        // A maneuver replaces the finish arrow even if its id matches the previous maneuver.
        reset()
        if (sendActive(true) == AdapterTxOutcome.BLOCKED) return AdapterTxOutcome.BLOCKED
        return send(command) ?: AdapterTxOutcome.BLOCKED
    }

    fun sendFinish(frame: ByteArray?, force: Boolean): AdapterTxOutcome? {
        val key = NavigationClusterSender.finishDirectionVisualKey(frame)
        if (!force && key == lastFinishKey && elapsedMs() - lastFinishAt in 0 until DUPLICATE_MS) {
            return null
        }
        val outcome = sendManeuver(AdapterCommand.loud("nav finish direction", frame))
        if (outcome == AdapterTxOutcome.WRITTEN) {
            lastFinishKey = key
            lastFinishAt = elapsedMs()
        }
        return outcome
    }

    private companion object {
        const val DUPLICATE_MS = 5000L
    }
}
