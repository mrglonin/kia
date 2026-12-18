package kia.app.diagnostics

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kia.app.core.settings.AppSettings

/** Last observations and state transitions from the existing readers. Never stores media text. */
internal object MediaSupportTrace {
    enum class SessionRead { READ, NO_SERVICE, DENIED, FAILED }
    enum class YandexTitle { UNKNOWN, PRESENT, EMPTY }
    enum class WidgetRead { ROW, NO_CURSOR, NO_USABLE_ROW, FAILED }
    enum class Selection { TRACK, SOURCE_ONLY, SEARCH, IDLE, NO_CANDIDATE, READ_ERROR }
    enum class Decision {
        ANDROID_PLAYING, UART_RADIO, UART_OFF, UART_RELEASE, PAUSED_HELD, IDLE,
        USB_CHANGED, USB_READY, ANDROID_RETRY, TUNER, UART_SOURCE, USB_WAIT,
    }

    private data class Value(val text: String, var seen: Long, val mediaOnly: Boolean)
    private val latest = linkedMapOf<String, Value>()
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)

    fun profile(profile: Int) {
        val code = when (profile) {
            AppSettings.MEDIA_PROFILE_UNIVERSAL_ANDROID -> "android"
            AppSettings.MEDIA_PROFILE_UART_REAL -> "uart"
            AppSettings.MEDIA_PROFILE_REDPOWER -> "redpower850"
            AppSettings.MEDIA_PROFILE_TEYES -> "teyes"
            else -> "off"
        }
        observe("profile", "media profile=$code", mediaOnly = true)
    }

    fun decision(value: Decision) {
        // A regular poll can report both the transport and the selected audio source.
        val slot = when (value) {
            Decision.USB_CHANGED, Decision.USB_READY, Decision.USB_WAIT -> "transport"
            Decision.ANDROID_RETRY, Decision.UART_RELEASE -> "recovery"
            else -> "decision"
        }
        // Repeated changes of USB epoch and actual deliveries are events, not poll samples.
        observe(slot, "media decision=${value.name}", mediaOnly = true,
            transition = value == Decision.USB_CHANGED || slot == "recovery")
    }

    fun playbackEvidence(playing: Boolean, newer: Boolean, timed: Boolean, active: Boolean, tuner: Boolean) {
        observe("evidence", "media lock playing=$playing newer=$newer timed=$timed audio=$active tuner=$tuner",
            mediaOnly = true)
    }

    fun redPower(session: Boolean, notice: Boolean, uart: Boolean) =
        observe("nw", "media nw session=$session notice=$notice uart_fm=$uart", mediaOnly = true)

    enum class Nwd { RADIO, MUSIC, BLUETOOTH, ANDROID, UNKNOWN, OTHER }
    fun nwdBt(service: NwdService, call: Int?, id3: Boolean) =
        observe("nwdBt", "media bc03 service=$service call=${call ?: "unknown"} id3=$id3", mediaOnly = true)
    enum class NwdService { IDLE, WAITING, UNAVAILABLE, INCOMPATIBLE, FAILED, CONNECTED }
    fun nwd(source: Nwd, service: NwdService, signal: Boolean, named: Boolean) =
        observe("nwd", "media nwd source=$source service=$service signal=$signal named=$named", mediaOnly = true)

    enum class Station { MANUAL, TUNER, DIRECTORY, FREQUENCY }
    fun station(value: Station) =
        observe("station", "media station=${value.name}", mediaOnly = true)

    private fun player(pkg: String?) = when (pkg) {
        "ru.yandex.music", "ru.yandex.radio" -> "yandex_music"
        "com.teyes.music.widget" -> "teyes_widget"
        "com.spd.media" -> "teyes_media"
        "com.spd.radio" -> "teyes_radio"
        "com.nw.radio", "com.nwd.radio", "com.redpower.radio" -> "redpower_radio"
        "com.nwd.android.music.ui" -> "redpower_music"
        "com.nwd.android.phone" -> "redpower_bt"
        "com.spd.home" -> "teyes_home"
        "com.spd.bluetooth", "com.android.bluetooth" -> "bluetooth"
        null, "" -> "none"
        else -> "other"
    }

    fun sessions(state: SessionRead, count: Int = 0, picked: String? = null,
                 title: Boolean = false, playing: Boolean = false, yandexSeen: Boolean? = null,
                 yandexTitle: YandexTitle = YandexTitle.UNKNOWN) {
        val extra = if (state == SessionRead.READ)
            " count=${count.coerceIn(0, 999)} yandex=${yandexSeen ?: "unknown"} y_title=${yandexTitle.name} pick=${player(picked)} title=$title playing=$playing"
            else ""
        observe("sessions", "media sessions ${state.name}$extra")
        val code = when (picked) {
            "ru.yandex.radio" -> "yandex_radio"
            "com.maxmpz.audioplayer" -> "poweramp"
            else -> player(picked)
        }
        observe("playback", "media player=$code playing=$playing", mediaOnly = true)
    }

    private fun comparison(value: String) = when (value) {
        "none", "same", "differs" -> value
        else -> "unknown"
    }

    fun titles(pkg: String?, metadata: Boolean, queueItem: String, queue: String, notification: String) =
        observe("titles", "media titles pick=${player(pkg)} metadata=$metadata " +
            "queue_item=${comparison(queueItem)} queue=${comparison(queue)} notification=${comparison(notification)}")

    fun widget(status: WidgetRead, yandex: Boolean = false, hasTitle: Boolean = false) {
        val extra = if (status == WidgetRead.ROW) " yandex=$yandex title=$hasTitle" else ""
        observe("widget", "media widget ${status.name}$extra")
    }

    fun selected(kind: Selection, pkg: String? = null, hasTitle: Boolean = false) {
        observe("selected", "media selected ${kind.name} source=${player(pkg)} title=$hasTitle")
    }

    fun usbReady(ready: Boolean) = observe("gate", "media teyes usb_gate=" + if (ready) "ready" else "waiting")

    @Synchronized private fun observe(slot: String, text: String, mediaOnly: Boolean = false,
                                      transition: Boolean = false) {
        val now = System.currentTimeMillis()
        val old = latest[slot]
        if (!transition && old?.text == text) {
            old.seen = now
        } else {
            latest[slot] = Value(text, now, mediaOnly)
            SupportEvents.detail("media", text, mediaOnly)
        }
    }

    @Synchronized fun snapshot(extended: Boolean = false): List<String> = latest.values.mapNotNull {
        if (it.mediaOnly && !extended) return@mapNotNull null
        val time = Instant.ofEpochMilli(it.seen).atZone(ZoneId.systemDefault()).format(clock)
        "last $time ${it.text}"
    }
}
