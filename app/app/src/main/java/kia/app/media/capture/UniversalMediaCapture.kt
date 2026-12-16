package kia.app.media.capture

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import kia.app.core.settings.AppSettings
import kia.app.diagnostics.MediaSupportTrace
import kia.app.diagnostics.MediaSupportTrace.Decision
import kia.app.media.cluster.MediaTxPolicy
import kia.app.protocol.adapter.AdapterGateway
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
    private var lastEpoch = 0L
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
        MediaSupportTrace.profile(AppSettings.mediaProfile(app))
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
        val session = androidMedia.readUniversalSnapshot()
        val audio = app.getSystemService(AudioManager::class.java)
        return scanWithSession(session, audio?.isMusicActive == true)
    }

    internal fun scanWithSession(session: AndroidMediaSessionClient.Snapshot?, audioActive: Boolean): Boolean {
        if (!AppSettings.universalMediaProfile(app)) return false
        val epoch = AdapterGateway.get(app).readyConnectionEpoch()
        if (epoch != lastEpoch) {
            lastPlayingSession = null
            lastEpoch = epoch
        }
        val mediaFeature = MediaFeature.get(app)
        val uartProfile = AppSettings.uartRealMediaProfile(app)
        val radio = radioMedia.readSnapshot()?.takeIf { it.hasFrequency() && it.isCurrent() }
        // Always inspect the current Android session, even when the unit last announced FM.
        val real = if (uartProfile) mediaFeature.sourceForPlayback(
            session?.playing == true && !MediaTxPolicy.isPhysicalRadioSource(null, session.packageName),
            session?.updatedElapsed ?: 0L, audioActive, radio != null,
        ) else null
        val nwSession = session?.packageName == RedPowerTuner.PACKAGE
        val nwNotice = MediaNotificationListener.redPowerTuner()?.current(
            otherPlayer = session?.playing == true && !nwSession || real?.off == true,
            tunerPaused = nwSession && session.playing == false,
            blocked = AppSettings.isMediaSessionPackageBlocked(app, RedPowerTuner.PACKAGE),
        )
        val nwTuning = if (nwSession && session.playing == true) {
            RadioStationStore.universalTuning(
                MediaTxPolicy.detectUniversalSource(null, session.packageName), session.artist, session.title,
            ) ?: nwNotice
        } else nwNotice
        MediaSupportTrace.redPower(nwSession, nwNotice != null, real?.radio() == true)
        if (real?.off == true) {
            lastPlayingSession = null
            MediaSupportTrace.decision(Decision.UART_OFF)
            return false
        }
        if (real?.radio() == true) {
            lastPlayingSession = null
            MediaSupportTrace.decision(Decision.UART_RADIO)
            RadioDirectory.refresh(app)
            if (radio != null && matchesRealRadioFrequency(
                    radio.source(), real.frequency, radio.frequencyText(),
                )) reportRadio(radio)
            else if (nwTuning != null && nwTuning.band == real.source &&
                matchesRealRadioFrequency(nwTuning.band, real.frequency, nwTuning.frequency)) {
                reportRedPower(nwTuning)
            }
            return true
        }
        if (real == null && radio != null && (radio.isSearching() || session?.playing != true)) {
            lastPlayingSession = null
            MediaSupportTrace.decision(Decision.TUNER)
            reportRadio(radio)
            return true
        }
        if (real == null && nwTuning != null) {
            lastPlayingSession = null
            MediaSupportTrace.decision(Decision.TUNER)
            reportRedPower(nwTuning)
            return true
        }
        if (session?.playing == true) {
            lastPlayingSession = session.packageName
            MediaSupportTrace.decision(Decision.ANDROID_PLAYING)
            reportAndroidMediaSession(session)
            return true
        }
        if (!uartProfile && reportLocalPlayer()) {
            lastPlayingSession = null
            return true
        }
        // A random paused session (often the previous player) is not a new track.
        if (session != null && MediaSessionSelectionPolicy.retainPaused(
                lastPlayingSession, session.packageName, audioActive,
            )) {
            MediaSupportTrace.decision(Decision.PAUSED_HELD)
            reportAndroidMediaSession(session)
            return true
        }
        lastPlayingSession = null
        MediaSupportTrace.decision(Decision.IDLE)
        mediaFeature.reportIdle("", "universal media empty", clearMetadata = true)
        return false
    }

    private fun reportRedPower(tuning: RadioStationStore.Tuning) {
        MediaFeature.get(app).report(tuning.band, RedPowerTuner.PACKAGE, tuning.frequency, tuning.name, -1L, true)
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
