package kia.app.core.audio

import android.content.Context
import android.media.MediaPlayer
import android.media.audiofx.AudioEffect
import android.media.audiofx.LoudnessEnhancer
import kia.app.core.AppLog
import kia.app.core.settings.AppSettings
import kotlin.math.log10
import kotlin.math.roundToInt

/** One instance per player. Never attach an effect to session zero (the output mix). */
internal class AlertGain(
    private val attenuate: (Float) -> Unit,
    private val createBoost: () -> Boost,
    private val failure: (RuntimeException) -> Unit,
) {
    internal interface Boost {
        fun target(millibels: Int)
        fun release()
    }

    constructor(context: Context, player: MediaPlayer) : this(
        { player.setVolume(it, it) },
        { SessionBoost(player.audioSessionId) },
        { AppLog.line(context, "Alert audio: player gain unavailable " + it.javaClass.simpleName) },
    )

    private var percent = AppSettings.ALERT_VOLUME_DEFAULT
    private var boost: Boost? = null
    private var boostUnavailable = false

    fun apply(requested: Int) {
        val next = requested.coerceIn(AppSettings.ALERT_VOLUME_MIN, AppSettings.ALERT_VOLUME_MAX)
        if (next == percent) return
        // MediaPlayer clamps volume at 1.0. Higher levels require a session-local
        // effect, which also compresses peaks that would otherwise clip.
        if (next <= 100) close()
        try {
            if (next < 100 || percent < 100) attenuate(minOf(1f, next / 100f))
            percent = next
            if (next > 100 && !boostUnavailable) {
                val effect = boost ?: createBoost().also { boost = it }
                effect.target((2000.0 * log10(next / 100.0)).roundToInt())
            }
        } catch (error: RuntimeException) {
            // Some head units lack a loudness effect. Keep playing at the original
            // level instead of losing the warning or retrying every heartbeat.
            if (next > 100) boostUnavailable = true
            close()
            failure(error)
        }
    }

    fun close() {
        val effect = boost ?: return
        boost = null
        try {
            effect.release()
        } catch (_: RuntimeException) {}
    }

    private class SessionBoost(sessionId: Int) : Boost {
        private val effect = LoudnessEnhancer(sessionId.also { require(it > 0) })

        override fun target(millibels: Int) {
            effect.setTargetGain(millibels)
            check(effect.setEnabled(true) == AudioEffect.SUCCESS)
        }

        override fun release() = effect.release()
    }
}
