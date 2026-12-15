package kia.app.media.cluster

/**
 * A head unit may restore a saved FM station before Android resumes playback.
 * Elapsed times here and in PlaybackState are on the same clock. A stale PLAYING
 * flag alone is insufficient to replace a live tuner.
 */
internal class UartPlaybackGate {
    private var lastSignal = -1L
    private var observedStopped = false
    private var resumed = false

    fun reset() {
        lastSignal = -1L
        observedStopped = false
        resumed = false
    }

    fun signal(elapsed: Long) {
        lastSignal = elapsed
        observedStopped = false
        resumed = false
    }

    fun yieldedToPlayer(
        now: Long,
        playing: Boolean,
        updatedElapsed: Long,
        audioActive: Boolean,
        liveTuner: Boolean,
    ): Boolean {
        if (lastSignal < 0 || now < lastSignal) return false
        if (!playing || liveTuner) {
            observedStopped = !playing
            resumed = false
            return false
        }
        // Some players do not supply a playback update time. Require a transition
        // observed here plus active audio in that case.
        if (observedStopped && audioActive && updatedElapsed == 0L) resumed = true
        val newerPlayback = updatedElapsed > lastSignal && updatedElapsed <= now
        return (newerPlayback || resumed && audioActive) && now - lastSignal >= RADIO_SETTLE_MS
    }

    private companion object {
        const val RADIO_SETTLE_MS = 2_500L
    }
}
