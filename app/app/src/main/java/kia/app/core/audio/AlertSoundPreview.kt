package kia.app.core.audio

import android.content.Context
import android.os.Handler
import android.os.Looper
import kia.app.core.settings.AppSettings
import kia.app.rcta.RctaSoundPlayer
import kia.app.sunroof.SunroofSoundPlayer

/** Main-thread arbitration. A sample may be cancelled by a warning, never the reverse. */
internal class AlertPreviewGate {
    private val warnings = mutableSetOf<Any>()
    private var cancel: Runnable? = null

    fun warningStarted(owner: Any) {
        warnings.add(owner)
        cancel?.run()
        cancel = null
    }

    fun warningStopped(owner: Any) {
        warnings.remove(owner)
    }

    fun begin(onCancel: Runnable): Boolean {
        if (warnings.isNotEmpty()) return false
        cancel?.run()
        cancel = onCancel
        return true
    }

    fun end(onCancel: Runnable) {
        if (cancel === onCancel) cancel = null
    }
}

/** An explicit, short audio check. No changes to warning switches, overlays or vehicle state. */
internal class AlertSoundPreview(context: Context) {
    private val app = context.applicationContext ?: context
    private val handler = Handler(Looper.getMainLooper())
    private val rcta = RctaSoundPlayer(app, liveWarning = false, sample = true)
    private val roof = SunroofSoundPlayer(app, sample = true)
    private val end = Runnable { stop() }

    fun playRcta(right: Boolean = false): Boolean {
        if (!gate.begin(end)) return false
        val mode = AppSettings.rctaSoundMode(app)
        rcta.apply(AppSettings.rctaStyle(app), mode, !right, right, true)
        // One phrase or a short section of the looping tone.
        handler.postDelayed(end, if (mode == AppSettings.RCTA_SOUND_VOICE) 2300L else 1400L)
        return true
    }

    fun playSunroof(): Boolean {
        if (!gate.begin(end)) return false
        // The phrase includes the 1200 ms amplifier warm-up.
        roof.play(true)
        handler.postDelayed(end, 4400L)
        return true
    }

    fun stop() {
        handler.removeCallbacks(end)
        rcta.stop()
        roof.stop()
        gate.end(end)
    }

    companion object {
        internal val gate = AlertPreviewGate()
    }
}
