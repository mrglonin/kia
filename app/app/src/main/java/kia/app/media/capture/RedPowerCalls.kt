package kia.app.media.capture

import android.content.Context
import android.os.Handler
import android.os.Looper
import kia.app.core.StateStore
import kia.app.core.model.CallState
import kia.app.core.settings.AppSettings
import kia.app.media.cluster.MediaClusterSender

/** Main-thread call ownership. Only a fresh BC03 observation can extend a call. */
internal class RedPowerCalls(private val app: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val sender = MediaClusterSender.get(app)
    private var stage = 0
    private var started = 0L
    private val expiry = Runnable { clear() }
    private val tick = Runnable {
        val current = StateStore.call()
        if (stage == 3 && current.active && AppSettings.callEnabled(app)) {
            showDuration(current)
        }
    }

    // Polls sometimes arrive a few milliseconds before the next second. Run the
    // clock independently, without extending the expiry of the last HFP event.
    private fun showDuration(call: CallState) {
        val now = System.currentTimeMillis()
        sender.redPowerCall(call.clusterLine(now))
        main.removeCallbacks(tick)
        main.postDelayed(tick, 1000L - (now - started).coerceAtLeast(0L) % 1000L)
    }

    fun update(state: RedPowerBluetooth.State) {
        if (!AppSettings.callEnabled(app)) return clear()
        val next = state.call ?: return
        if (next == 0) return clear()
        main.removeCallbacks(expiry)
        main.postDelayed(expiry, 5000L)
        val now = System.currentTimeMillis()
        if (stage != next) {
            main.removeCallbacks(tick)
            started = now
        }
        stage = next
        val label = when (stage) {
            1 -> "Исходящий"
            2 -> "Входящий"
            else -> "Разговор"
        }
        val call = CallState.active(state.name.ifEmpty { label }, "", label, started)
        val previous = StateStore.call()
        if (!previous.active || previous.source != label || previous.name != call.name || now - previous.updatedAt >= 950L) {
            StateStore.setCall(app, call)
        }
        if (stage == 3) showDuration(call)
        else sender.redPowerCall(if (state.name.isEmpty()) label else "$label · ${state.name}".take(28))
    }

    fun clear() {
        main.removeCallbacks(expiry)
        main.removeCallbacks(tick)
        if (stage == 0) return
        stage = 0
        StateStore.setCall(app, CallState.empty())
        // Only the next sample, taken from the current MCU source, may resume playback.
        sender.redPowerCall(null)
    }
}
