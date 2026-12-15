package kia.app.diagnostics

import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.ArrayDeque
import java.util.Locale
import kia.app.protocol.adapter.AdapterTxOutcome
import kia.app.protocol.adapter.MediaSourceKind

/** In-memory projection of actual log entries. Only bounded codes, outcomes and timing are retained. */
internal object SupportEvents {
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
    private val sources = MediaSourceKind.values().joinToString("|") { it.name }
    private val schedule = Regex("^SCHEDULE source=($sources) delay=([0-9]{1,4})ms$")
    private val sourceRx = Regex("^SOURCE_RX raw=0x[0-9A-F]{2} kind=($sources)(?: |$)")
    private val recover = Regex("^SOURCE_RX same ($sources); recover current text once$")
    private val mediaRx = Regex("^Media (RX(?: (?:source|radio search|idle))?(?: held by call)?|resend(?: held by call)?): Мультимедиа: (USB|BT|AM|TEYES|FM|OTHER) \\| ")
    private val rings = mutableMapOf<String, ArrayDeque<Pair<Long, String>>>()
    private val media = MediaEventWindow()
    private var usbStatus: String? = null
    private var serial = 0L

    // Examine a single original entry, never split raw text or interpret embedded newlines as events.
    fun appLog(message: String) {
        val entry = when {
            message.startsWith("Media ") -> {
                val match = mediaRx.find(message) ?: return
                val mode = match.groupValues[1]
                val action = when {
                    mode.contains("held by call") -> "held"
                    mode.startsWith("resend") -> "resend"
                    mode.endsWith("idle") -> "idle"
                    mode.endsWith("source") -> "source"
                    mode.endsWith("radio search") -> "search"
                    else -> "capture"
                }
                "media" to "media $action source=${match.groupValues[2]}"
            }
            message.startsWith("Navigation route changed: ") -> "nav" to "nav route changed"
            message.startsWith("Navigation route rerouting hold: ") -> "nav" to "nav route rerouting"
            message.startsWith("USB rx bad checksum: ") -> "usb" to "usb rx bad checksum"
            message == "Health monitor: USB reader stalled; reconnecting" -> "usb" to "usb reconnect stalled read"
            else -> return
        }
        add(entry.first, entry.second)
    }

    fun mediaJournal(message: String) {
        schedule.matchEntire(message)?.let {
            add("media", "media schedule source=${it.groupValues[1]} delay=${it.groupValues[2]}ms")
            return
        }
        sourceRx.find(message)?.let {
            add("media", "media adapter source=${it.groupValues[1]}")
            return
        }
        recover.matchEntire(message)?.let { add("media", "media recover source=${it.groupValues[1]}") }
    }

    fun usbQuietProbe(outcome: AdapterTxOutcome?) {
        if (outcome != null) add("usb", "usb quiet rx version probe outcome=${outcome.name}")
    }

    @Synchronized fun usbStatus(connected: Boolean, message: String?) {
        val status = when {
            connected -> "connected"
            message == null -> return
            message.startsWith("USB: ждём разрешение ") -> "permission pending"
            message.startsWith("USB: запрошено разрешение ") -> "permission requested"
            message.startsWith("USB: не удалось открыть ") -> "open failed"
            message.startsWith("USB: ошибка") -> "error"
            message.startsWith("USB: переподключение ") -> "reconnecting"
            message.startsWith("USB: запись остановлена ") -> "write stopped"
            message.startsWith("USB: чтение остановлено ") -> "read stopped"
            message == "USB: адаптер не найден" || message == "USB: подходящий адаптер не найден" -> "not found"
            message == "USB: закрыто" -> "closed"
            message == "USB: поток чтения завершился" -> "reader stopped"
            else -> return
        }
        add("usb", "usb $status", includeInMedia = status != usbStatus)
        usbStatus = status
    }

    // Callers project only known states and presence flags; raw logs and payloads never enter here.
    fun detail(domain: String, event: String, mediaOnly: Boolean = false) {
        if (domain !in setOf("media", "nav") || event.length !in 1..125 || event.any { it !in ' '..'~' }) return
        add(domain, event, mediaOnly = mediaOnly)
    }

    fun tx(label: String, command: Int, outcome: AdapterTxOutcome?) {
        if (outcome == null) return
        val domain = when {
            command in 0x20..0x25 && (label.startsWith("media ") || label.startsWith("Текст ")) -> "media"
            command == 0x7a && (label.startsWith("media ") || label.startsWith("Источник 0x7A ") ||
                label == "Сброс media source 0x7A") -> "media"
            label.startsWith("nav ") && command in setOf(0x44, 0x45, 0x47, 0x48, 0x49, 0x4a) -> "nav"
            else -> return
        }
        val code = command.toString(16).uppercase(Locale.ROOT)
        val active = when {
            command != 0x48 -> ""
            label == "nav active on" -> " active=on"
            label == "nav active off" -> " active=off"
            else -> ""
        }
        add(domain, "$domain tx cmd=0x$code outcome=${outcome.name}$active")
    }

    @Synchronized private fun add(domain: String, safeText: String,
                                  includeInMedia: Boolean = domain == "media", mediaOnly: Boolean = false) {
        val line = "${LocalTime.now().format(clock)} $safeText"
        if (includeInMedia) media.add(line)
        if (mediaOnly) return
        val bucket = rings.getOrPut(domain) { ArrayDeque() }
        if (bucket.size == 150) bucket.removeFirst()
        bucket.addLast(++serial to line)
    }

    @Synchronized fun snapshot(topic: String, limit: Int = 150): List<String> {
        if (topic == "media") return media.snapshot(limit)
        return rings.filterKeys { topic == "general" || topic == it || it == "usb" }
            .values.flatten().sortedBy { it.first }.takeLast(limit).map { it.second }
    }
}

/** Pin startup and keep a rolling tail. Only projected events, never raw log lines. */
internal class MediaEventWindow {
    private val startup = mutableListOf<String>()
    private val recent = ArrayDeque<String>()

    fun add(line: String) {
        if (startup.size < 24) {
            startup.add("start $line")
        } else {
            if (recent.size == 126) recent.removeFirst()
            recent.addLast(line)
        }
    }

    fun snapshot(limit: Int): List<String> =
        startup.take(limit) + recent.toList().takeLast((limit - startup.size).coerceAtLeast(0))
}
