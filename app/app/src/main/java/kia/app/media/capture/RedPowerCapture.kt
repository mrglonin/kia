package kia.app.media.capture

import android.content.Context
import android.database.ContentObserver
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import java.util.concurrent.Executor
import kia.app.core.StateStore
import kia.app.core.settings.AppSettings
import kia.app.diagnostics.MediaSupportTrace
import kia.app.diagnostics.MediaSupportTrace.Nwd
import kia.app.media.capture.RedPowerProtocol.Endpoint
import kia.app.media.domain.CallFeature
import kia.app.media.domain.MediaFeature
import kia.app.media.domain.RadioDirectory
import kia.app.media.domain.RadioStationStore

/** One instance per activation. All queries and connection callbacks run off the main thread.
 * A binder belongs only to the current MCU source, never to the last station or player. */
internal class RedPowerCapture(private val app: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("KiaRedPower")
    private lateinit var worker: Handler
    private val executor = Executor { if (active) worker.post(it) }
    @Volatile private var active = false
    private var observer: ContentObserver? = null
    private val link = RedPowerLink(app, executor, ::refresh, ::unsubscribe)
    private val bluetooth = RedPowerBluetooth(app, executor, ::refresh)
    private val calls = RedPowerCalls(app)
    private var source = Nwd.UNKNOWN
    private var callback: RedPowerProtocol.MusicCallback? = null
    private var metadata: RedPowerProtocol.Track? = null
    private var sourceReadyAt = 0L
    private var waitingTitle: String? = null
    private var waitUntil = 0L
    private var lastPlayer: String? = null

    // A skip just before a scheduled title must invalidate the old title without
    // waiting a full polling interval. Never subscribe a second time to the same token.
    private val sessions = mutableListOf<MediaController>()
    private val changes = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = changed()
        override fun onPlaybackStateChanged(state: PlaybackState?) = changed()
        override fun onSessionDestroyed() = changed()
        private fun changed() {
            if (!active) return
            worker.removeCallbacks(poll)
            worker.post(poll)
        }
    }

    private fun watch(next: List<MediaController>) {
        sessions.removeAll { old ->
            val lost = next.none { it.sessionToken == old.sessionToken }
            if (lost) runCatching { old.unregisterCallback(changes) }
            lost
        }
        for (controller in next) {
            if (sessions.none { it.sessionToken == controller.sessionToken }) {
                runCatching { controller.registerCallback(changes, main) }.onSuccess { sessions.add(controller) }
            }
        }
    }

    fun start() {
        if (StateStore.call().active) CallFeature.get(app).stop()
        thread.start()
        worker = Handler(thread.looper)
        active = true
        MediaSupportTrace.profile(AppSettings.MEDIA_PROFILE_REDPOWER)
        RadioDirectory.refresh(app)
        worker.post {
            if (!active) return@post
            val watch = object : ContentObserver(worker) {
                override fun onChange(selfChange: Boolean) = refresh()
            }
            try {
                app.contentResolver.registerContentObserver(Settings.System.getUriFor(RedPowerProtocol.SOURCE), false, watch)
                observer = watch
            } catch (_: RuntimeException) {
                // The periodic read also covers units which restrict settings observers.
            }
            refresh()
        }
    }

    fun stop() {
        active = false
        watch(emptyList())
        calls.clear()
        worker.post {
            observer?.let { runCatching { app.contentResolver.unregisterContentObserver(it) } }
            link.close()
            bluetooth.close()
            thread.quitSafely()
        }
    }

    private fun readSource(): Nwd {
        fun read(key: String) = try {
            Settings.System.getInt(app.contentResolver, key, Int.MIN_VALUE).takeUnless { it == Int.MIN_VALUE }
        } catch (_: RuntimeException) { null }
        return RedPowerProtocol.source(read(RedPowerProtocol.SOURCE) ?: read(RedPowerProtocol.FALLBACK_SOURCE))
    }

    private fun subscribe(service: IBinder) {
        if (callback != null) return
        lateinit var listener: RedPowerProtocol.MusicCallback
        listener = RedPowerProtocol.MusicCallback { next ->
            executor.execute {
                if (listener === callback && metadata != next) {
                    metadata = next
                    refresh()
                }
            }
        }
        callback = listener
        runCatching { RedPowerProtocol.subscribe(service, listener) }
    }

    private fun unsubscribe(service: IBinder) {
        callback?.let { runCatching { RedPowerProtocol.unsubscribe(service, it) } }
        callback = null
        metadata = null
        waitingTitle = null
    }

    private val poll = Runnable { refresh() }

    private fun refresh() {
        if (!active) return
        worker.removeCallbacks(poll)
        val current = readSource()
        if (current != source) {
            link.close()
            waitingTitle = null
            source = current
            // The MCU can switch before the tuner/BC03 publishes its new metadata.
            // Re-read it after the transition instead of flashing the old preset or ID3.
            sourceReadyAt = if (current == Nwd.RADIO || current == Nwd.BLUETOOTH)
                SystemClock.elapsedRealtime() + 200L else 0L
        }
        val endpoint = when (source) {
            Nwd.RADIO -> Endpoint.TUNER
            Nwd.MUSIC -> Endpoint.MUSIC
            else -> null
        }
        val service = link.service(endpoint)
        val bt = bluetooth.sample(source == Nwd.BLUETOOTH, AppSettings.callEnabled(app))
        var radio: RadioStationStore.Tuning? = null
        var music = bt.track
        try {
            if (service != null) {
                if (source == Nwd.RADIO) radio = RedPowerProtocol.frequency(service)
                if (source == Nwd.MUSIC) {
                    music = RedPowerProtocol.track(service, metadata)
                    subscribe(service)
                }
            }
        } catch (_: Exception) {
            link.fail()
        }
        // A tune or a slow service read may coincide with a source switch.
        if (current != readSource()) {
            worker.post(poll)
            return
        }
        // The title getter may win the race against the first MusicBean callback.
        // Coalesce just this incomplete sample; never delay a complete artist/title pair.
        var delay = 1000L
        if (current == Nwd.MUSIC && music != null && music.artist.isBlank() && metadata?.title != music.title &&
            AppSettings.mediaTextMode(app) == AppSettings.MEDIA_TEXT_ARTIST_THEN_TRACK) {
            val now = SystemClock.elapsedRealtime()
            if (waitingTitle != music.title) {
                waitingTitle = music.title
                waitUntil = now + 250
            }
            if (now < waitUntil) {
                delay = waitUntil - now
                music = null
            }
        } else waitingTitle = null
        val settle = sourceReadyAt - SystemClock.elapsedRealtime()
        val sample = if (settle > 0) {
            delay = settle
            Sample(current)
        } else Sample(current, radio, music)
        val health = link.status
        main.post {
            if (!active || AppSettings.mediaProfile(app) != AppSettings.MEDIA_PROFILE_REDPOWER) return@post
            calls.update(bt)
            MediaSupportTrace.nwd(current, health, radio != null || music != null,
                !radio?.name.isNullOrBlank() || !music?.artist.isNullOrBlank())
            val session = if (sample.acceptsAndroid) {
                try {
                    AndroidMediaSessionClient.get(app).readRedPowerSnapshot(::watch)
                } catch (_: RuntimeException) {
                    watch(emptyList())
                    MediaSupportTrace.sessions(MediaSupportTrace.SessionRead.FAILED)
                    null
                }
            } else {
                watch(emptyList())
                null
            }
            lastPlayer = sample.report(app, session, lastPlayer)
        }
        worker.postDelayed(poll, delay)
    }

    internal data class Sample(
        val source: Nwd,
        val tuning: RadioStationStore.Tuning? = null,
        val track: RedPowerProtocol.Track? = null,
    ) {
        val acceptsAndroid get() = source == Nwd.ANDROID || source == Nwd.UNKNOWN

        fun report(app: Context, session: AndroidMediaSessionClient.Snapshot?, previous: String?): String? {
            val media = MediaFeature.get(app)
            if (source == Nwd.RADIO && tuning != null) {
                MediaSupportTrace.decision(MediaSupportTrace.Decision.TUNER)
                media.report(tuning.band, RedPowerProtocol.RADIO, tuning.frequency, tuning.name, -1L, true)
                return null
            }
            if (source == Nwd.MUSIC && track != null) {
                media.report("USB", RedPowerProtocol.PLAYER, track.artist, track.title, -1L, track.playing)
                return null
            }
            if (source == Nwd.BLUETOOTH && track != null) {
                media.report("Bluetooth", RedPowerProtocol.PHONE, track.artist, track.title, -1L, track.playing)
                return null
            }
            if (acceptsAndroid && session != null &&
                (session.playing || session.packageName == previous)) {
                MediaSupportTrace.decision(if (session.playing) MediaSupportTrace.Decision.ANDROID_PLAYING
                    else MediaSupportTrace.Decision.PAUSED_HELD)
                val label = when (session.packageName) {
                    "ru.yandex.music" -> "Яндекс Музыка"
                    "ru.yandex.radio" -> "Яндекс Радио"
                    "com.apple.android.music" -> "Apple Music"
                    "com.spotify.music" -> "Spotify"
                    else -> "Android"
                }
                media.report(label, session.packageName, session.artist, session.title, session.remainingMs, session.playing)
                return session.packageName
            }
            MediaSupportTrace.decision(MediaSupportTrace.Decision.IDLE)
            media.reportIdle("", "NWD waiting for current media", clearMetadata = true)
            return null
        }
    }
}
