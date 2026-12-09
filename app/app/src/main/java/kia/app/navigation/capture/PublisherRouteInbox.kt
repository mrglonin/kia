package kia.app.navigation.capture

import java.util.ArrayDeque

/** Process-local input history. Preserve the exact string, including fields not yet supported by the dash. */
internal class PublisherRouteHistory {
    data class Entry(val payload: String, val verified: Boolean)
    private val recent = ArrayDeque<Entry>()
    private var verifiedCount = 0L
    private var unattributedCount = 0L

    @Synchronized fun keep(payload: String, verified: Boolean) {
        if (verified) verifiedCount++ else unattributedCount++
        if (recent.size == 32) recent.removeFirst()
        recent.addLast(Entry(payload, verified))
    }
    @Synchronized fun last(): Entry? = recent.peekLast()
    @Synchronized fun status(): String? =
        if (verifiedCount == 0L && unattributedCount == 0L) null
        else "От сервиса получено: ${verifiedCount + unattributedCount}. Подтверждённый источник: $verifiedCount, только диагностика: $unattributedCount."
}

internal object PublisherRouteInbox {
    private val history = PublisherRouteHistory()
    fun receive(raw: String, verified: Boolean) = history.keep(raw, verified)
    fun statusLine(): String? = history.status()
}
