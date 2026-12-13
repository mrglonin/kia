package kia.app.navigation.domain

import kia.app.navigation.capture.YnkLight
import kia.app.navigation.capture.YnkRoadEvent

/** Что водитель разрешил показывать вместо улицы. Интервал — от начала одного показа до начала следующего. */
internal data class YnkTextOptions(
    val lights: Boolean, val lightMeters: Int, val events: Boolean, val jams: Boolean, val intervalSeconds: Int,
) {
    val any get() = lights || events || jams
}

/**
 * Короткий текст, который на время заменяет улицу на приборке: светофор впереди, дорожные события, пробки.
 * Светофор держится, пока до него не больше выбранного расстояния; события и пробки показываются по очереди.
 * На приборку помещается 28 знаков.
 */
internal class YnkTextGuide {
    private var light: YnkLight? = null
    private var lightAt = 0L
    private var lightShown = false
    private var events: List<YnkRoadEvent> = emptyList()
    private var eventsAt = 0L
    private var jam: Int? = null
    private var jamAt = 0L
    private var cycleAt = NEVER

    fun updateLight(next: YnkLight?, now: Long) { light = next; lightAt = now }
    fun updateEvents(next: List<YnkRoadEvent>, now: Long) { events = next; eventsAt = now }
    fun updateJam(next: Int?, now: Long) { jam = next; jamAt = now }

    /** Маршрут сменился. Балл пробок относится к городу, поэтому остаётся. */
    fun clearRoute() {
        light = null
        lightShown = false
        events = emptyList()
        cycleAt = NEVER
    }

    /** null — показывать обычную строку. */
    fun text(options: YnkTextOptions, now: Long): String? {
        lightText(options, now)?.let { return it }
        val messages = listOfNotNull(
            if (options.events) eventText(now) else null,
            if (options.jams) jamText(now) else null,
        )
        if (cycleAt == NEVER || now - cycleAt >= options.intervalSeconds * 1000L) {
            if (messages.isEmpty()) return null
            cycleAt = now
        }
        return messages.getOrNull(((now - cycleAt) / SHOW_MS).toInt())
    }

    private fun lightText(options: YnkTextOptions, now: Long): String? {
        val value = light
        val age = now - lightAt
        // Запас не даёт строке мигать, когда расстояние дрожит на границе.
        val limit = options.lightMeters + if (lightShown) HYSTERESIS_METERS else 0
        lightShown = options.lights && value != null && age in 0L..FRESH_MS && value.meters in 0..limit
        if (!lightShown) return null
        val text = StringBuilder("Светофор")
        if (value!!.meters >= NEAR_METERS) text.append(' ').append(roundMeters(value.meters)).append(" м")
        // Старый цвет опаснее, чем никакого. Досчитали до нуля — сигнал сменился, а новый ещё не пришёл.
        val left = value.seconds?.let { it - (age / 1000L).toInt() }
        if (value.color.isNotEmpty() && age <= COLOR_FRESH_MS && (left == null || left > 0)) {
            text.append(' ').append(value.color)
            if (left != null) text.append(' ').append(left).append(" с")
        }
        return text.toString()
    }

    private fun eventText(now: Long): String? {
        if (now - eventsAt !in 0L..FRESH_MS) return null
        val event = events.filter { it.meters in 1..EVENT_MAX_METERS }.minByOrNull { it.meters } ?: return null
        return "${event.label} ${roundMeters(event.meters)} м"
    }

    private fun jamText(now: Long): String? {
        val value = jam?.takeIf { now - jamAt in 0L..JAM_FRESH_MS && it in 0..10 } ?: return null
        val word = when (value) { 1 -> "балл"; in 2..4 -> "балла"; else -> "баллов" }
        return "Пробки $value $word"
    }

    companion object {
        /** Сколько держится одно событие или балл пробок. */
        const val SHOW_MS = 5_000L
        private const val NEVER = Long.MIN_VALUE
        /** YNK повторяет полное состояние раз в 15 с. */
        private const val FRESH_MS = 40_000L
        private const val COLOR_FRESH_MS = 20_000L
        /** До YNK 1.2.12 балл приходил только при смене. */
        private const val JAM_FRESH_MS = 30 * 60_000L
        private const val HYSTERESIS_METERS = 20
        private const val NEAR_METERS = 15
        private const val EVENT_MAX_METERS = 1_000

        /** Округляем только текст на приборке. Пороги показа проверяем по исходным метрам. */
        internal fun cameraDistance(meters: Double, source: String?): String {
            if (!meters.isFinite() || meters < 0.0) return ""
            if (meters >= 1000.0 && source != null && (source.endsWith(" км") || source.endsWith(" km")))
                return source
            // The decoder already normalized the unit. Do not round a fraction twice near 5 m.
            val whole = if (meters > 0) meters.toInt().coerceAtLeast(1) else 0
            return "${roundMeters(whole)} м"
        }

        internal fun roundMeters(meters: Int): Int {
            if (meters <= 0) return 0
            return ((meters + 5L) / 10).toInt().coerceIn(1, Int.MAX_VALUE / 10) * 10
        }
    }
}
