package kia.app.media.cluster

/**
 * A head unit may restore a saved FM station before Android resumes playback.
 * Elapsed times here and in PlaybackState are on the same clock. A stale PLAYING
 * flag alone is insufficient to replace a live tuner.
 */
internal class UartPlaybackGate {
    enum class Signal { CHANGED, REPEATED, IGNORE }

    private var key: String? = null
    private var receivedAt = -1L
    private var sourceSince = -1L
    private var repeating = false
    private var stoppedUpdate = -1L

    fun reset() {
        key = null
        receivedAt = -1L
        sourceSince = -1L
        repeating = false
        stoppedUpdate = -1L
    }

    fun signal(nextKey: String, elapsed: Long): Signal {
        if (elapsed < receivedAt) return Signal.IGNORE
        val continuous = elapsed - receivedAt <= REPEAT_WINDOW_MS
        receivedAt = elapsed
        if (key == nextKey) {
            // Age a continuous stream from its first frame. After silence, playback
            // predating a fresh selection of the same station is no longer evidence.
            if (sourceSince >= 0L) {
                repeating = continuous
                if (!continuous) {
                    sourceSince = elapsed
                    stoppedUpdate = -1L
                }
                return Signal.REPEATED
            }
            // After release, only suppress an ongoing stream of identical statuses.
            // An isolated FM selection, a retune or a gap in the stream takes priority.
            if (repeating && continuous) return Signal.IGNORE
        }
        key = nextKey
        sourceSince = elapsed
        repeating = false
        stoppedUpdate = -1L
        return Signal.CHANGED
    }

    fun endPlayback() {
        if (sourceSince < 0L) repeating = false
    }

    fun newerPlayback(now: Long, updatedElapsed: Long): Boolean =
        updatedElapsed > sourceSince && updatedElapsed <= now

    fun yieldedToPlayer(
        now: Long,
        playing: Boolean,
        updatedElapsed: Long,
        audioActive: Boolean,
        liveTuner: Boolean,
    ): Boolean {
        if (sourceSince < 0 || now < sourceSince) return false
        if (!playing || liveTuner) {
            stoppedUpdate = if (!liveTuner && !audioActive && updatedElapsed <= now) updatedElapsed else -1L
            return false
        }
        // A player may keep the position timestamp across a pause. For an old timestamp
        // require an observed timed pause and audio restarting. A missing session (0)
        // cannot by itself turn an old cached PLAYING snapshot into a fresh one.
        val restarted = audioActive && stoppedUpdate >= 0L &&
            (updatedElapsed == 0L || stoppedUpdate > 0L && updatedElapsed in stoppedUpdate..now)
        if (now - sourceSince < RADIO_SETTLE_MS || !(newerPlayback(now, updatedElapsed) || restarted)) {
            return false
        }
        sourceSince = -1L
        return true
    }

    private companion object {
        const val RADIO_SETTLE_MS = 2_500L
        // Five-second status reports can continue after the much shorter settling period.
        const val REPEAT_WINDOW_MS = 7_500L
    }
}
