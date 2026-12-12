package kia.app.media.capture

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import kia.app.core.settings.AppSettings
import kia.app.media.domain.MediaFeature
import kia.app.media.domain.RadioDirectory
import kia.app.media.domain.RadioStationStore

internal class UniversalMediaCapture(context: Context) {
    private val app: Context
    private val androidMedia: AndroidMediaSessionClient
    private val radioMedia: SpdRadioServiceClient
    private val localPlayer: SpdMediaServiceClient
    private val handler: Handler = Handler(Looper.getMainLooper())
    private var running: Boolean = false
    private var lastPlayingSession: String? = null

    private val poll: Runnable =
        object : Runnable {
            override fun run() {
                if (!running) return
                scanNow()
                handler.postDelayed(this, UniversalMediaCapture.POLL_MS)
            }
        }

    init {
        this.app = context.applicationContext ?: context
        this.androidMedia = AndroidMediaSessionClient.get(app)
        this.radioMedia = SpdRadioServiceClient.get(app)
        this.localPlayer = SpdMediaServiceClient.get(app)
    }

    fun start() {
        if (running) return
        running = true
        RadioDirectory.refresh(app)
        radioMedia.start()
        handler.post(poll)
    }

    fun stop() {
        if (!running) return
        running = false
        lastPlayingSession = null
        handler.removeCallbacks(poll)
        radioMedia.stop()
        localPlayer.stop()
    }

    fun scanNow(): Boolean {
        if (!AppSettings.universalMediaProfile(app)) return false
        val mediaFeature = MediaFeature.get(app)
        val uartProfile = AppSettings.uartRealMediaProfile(app)
        val uartHasRealSource = uartProfile && mediaFeature.hasRealSource()
        if (uartHasRealSource && mediaFeature.hasRealRadioSource()) {
            RadioDirectory.refresh(app)
            val radio = radioMedia.readSnapshot()
            if (
                radio != null &&
                    radio.hasFrequency() &&
                    radio.isCurrent() &&
                    UniversalMediaCapture.matchesRealRadioFrequency(
                        radio.source(),
                        mediaFeature.realRadioFrequency(),
                        radio.frequencyText(),
                    )
            ) {
                reportRadio(radio)
            }
            // The head unit's real FM/AM source remains authoritative until another 0x7A source
            // arrives. A stale Android PLAYING session must not overwrite it on the next poll.
            return true
        }

        val radio = if (uartHasRealSource) null else radioMedia.readSnapshot()?.takeIf {
            it.hasFrequency() && it.isCurrent()
        }
        if (radio != null && (uartProfile || radio.isSearching())) {
            lastPlayingSession = null
            reportRadio(radio)
            return true
        }

        val session = androidMedia.readUniversalSnapshot()
        if (session != null && (session.isPlaying() || uartProfile)) {
            if (session.isPlaying()) lastPlayingSession = session.packageName
            reportAndroidMediaSession(session)
            return true
        }
        if (radio != null) {
            lastPlayingSession = null
            reportRadio(radio)
            return true
        }
        if (!uartProfile) {
            if (reportLocalPlayer()) {
                lastPlayingSession = null
                return true
            }
            val audio = app.getSystemService(AudioManager::class.java)
            if (
                session != null &&
                MediaSessionSelectionPolicy.retainPaused(
                    lastPlayingSession, session.packageName, audio?.isMusicActive == true,
                )
            ) {
                reportAndroidMediaSession(session)
                return true
            }
            lastPlayingSession = null
        }
        mediaFeature.reportIdle("", "universal media empty", clearMetadata = !uartProfile)
        return false
    }

    private fun reportLocalPlayer(): Boolean {
        val player = SpdMediaServiceClient.PACKAGE
        if (AppSettings.isMediaSessionPackageBlocked(app, player)) return false
        val snapshot = localPlayer.readNowPlaying() ?: return false
        if (!snapshot.isPlaying() || !snapshot.hasText()) return false
        MediaFeature.get(app)
            .report("USB", player, snapshot.artist, snapshot.title, snapshot.remainingMs(), true)
        return true
    }

    private fun reportAndroidMediaSession(snapshot: AndroidMediaSessionClient.Snapshot) {
        MediaFeature.get(app)
            .report(
                null,
                snapshot.packageName,
                snapshot.artist,
                snapshot.title,
                snapshot.remainingMs,
                snapshot.playing,
            )
    }

    private fun reportRadio(radio: SpdRadioServiceClient.Snapshot) {
        val frequency: String? = radio.frequencyText()
        if (TextUtils.isEmpty(frequency)) return
        val source: String = radio.source()!!
        MediaFeature.get(app)
            .report(
                source,
                SpdRadioServiceClient.PACKAGE,
                frequency,
                radio.stationNameForUniversal(),
                -1L,
                radio.isPlaying(),
            )
    }

    companion object {
        private const val POLL_MS: Long = 1000L

        @JvmStatic
        fun matchesRealRadioFrequency(
            source: String?,
            realFrequency: String?,
            snapshotFrequency: String?,
        ): Boolean {
            val expected: String? = RadioStationStore.normalizeFrequencyInput(source, realFrequency)
            val actual: String? =
                RadioStationStore.normalizeFrequencyInput(source, snapshotFrequency)
            return expected!!.isEmpty() || expected.equals(actual)
        }
    }
}
