package kia.app.diagnostics

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Last observations and state transitions from the existing readers. Never stores media text. */
internal object MediaSupportTrace {
    enum class SessionRead { READ, NO_SERVICE, DENIED, FAILED }
    enum class YandexTitle { UNKNOWN, PRESENT, EMPTY }
    enum class WidgetRead { ROW, NO_CURSOR, NO_USABLE_ROW, FAILED }
    enum class Selection { TRACK, SOURCE_ONLY, SEARCH, IDLE, NO_CANDIDATE, READ_ERROR }

    private data class Value(val text: String, var seen: Long)
    private val latest = linkedMapOf<String, Value>()
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)

    private fun player(pkg: String?) = when (pkg) {
        "ru.yandex.music", "ru.yandex.radio" -> "yandex_music"
        "com.teyes.music.widget" -> "teyes_widget"
        "com.spd.media" -> "teyes_media"
        "com.spd.radio" -> "teyes_radio"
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
    }

    fun titles(pkg: String?, metadata: Boolean, queueItem: String, queue: String, notification: String) =
        observe("titles", "media titles pick=${player(pkg)} metadata=$metadata queue_item=$queueItem queue=$queue notification=$notification")

    fun widget(status: WidgetRead, yandex: Boolean = false, hasTitle: Boolean = false) {
        val extra = if (status == WidgetRead.ROW) " yandex=$yandex title=$hasTitle" else ""
        observe("widget", "media widget ${status.name}$extra")
    }

    fun selected(kind: Selection, pkg: String? = null, hasTitle: Boolean = false) {
        observe("selected", "media selected ${kind.name} source=${player(pkg)} title=$hasTitle")
    }

    fun usbReady(ready: Boolean) = observe("gate", "media teyes usb_gate=" + if (ready) "ready" else "waiting")

    @Synchronized private fun observe(slot: String, text: String) {
        val now = System.currentTimeMillis()
        val old = latest[slot]
        if (old?.text == text) {
            old.seen = now
        } else {
            latest[slot] = Value(text, now)
            SupportEvents.detail("media", text)
        }
    }

    @Synchronized fun snapshot(): List<String> = latest.values.map {
        val time = Instant.ofEpochMilli(it.seen).atZone(ZoneId.systemDefault()).format(clock)
        "last $time ${it.text}"
    }
}
