package kia.app.navigation.capture

import kotlin.math.roundToLong

/** Monotonic timestamps from this process. No navigation payload is persisted. */
internal class MviteRouteReception<G : Any> {
    private var epoch: Long? = null
    private var envelopeAt: Long? = null
    private var grant: G? = null
    private var event: Field? = null
    private var maneuver: Field? = null
    private var arrival: Field? = null
    private var remaining: Field? = null
    private var distance: Field? = null
    private data class Field(val text: String, val at: Long)

    @Synchronized fun reset() {
        epoch = null
        envelopeAt = null
        grant = null
        event = null
        clearRoute()
    }

    private fun clearRoute() { maneuver = null; arrival = null; remaining = null; distance = null }

    @Synchronized fun envelope(usbEpoch: Long, now: Long) {
        if (epoch != usbEpoch) reset()
        epoch = usbEpoch
        envelopeAt = now
    }

    @Synchronized fun seenWith(current: G): Boolean = current === grant

    @Synchronized fun valid(current: G, message: MviteNavigationMessage, now: Long, live: Boolean) {
        if (grant !== current || !live) clearRoute()
        grant = current
        val label = when (message.kind) {
            MviteNavigationMessage.Kind.MANEUVER -> "Maneuver"
            MviteNavigationMessage.Kind.ROUTE_ACTIVE -> "RouteActive (" + (if (message.active) "маршрут активен" else "маршрут завершён") + ")"
            MviteNavigationMessage.Kind.ROUTE_DISTANCE -> "Eta.DistanceLeft"
            MviteNavigationMessage.Kind.REMAINING_TIME -> "Eta.TimeLeft"
            MviteNavigationMessage.Kind.ARRIVAL_TIME -> "Eta.ArrivalTime"
            MviteNavigationMessage.Kind.EXIT_NUMBER -> "Maneuver.ExitNumber"
            MviteNavigationMessage.Kind.SPEED_LIMIT -> "SpeedLimit"
            MviteNavigationMessage.Kind.OVERSPEED -> "SpeedLimit.Alarm"
            MviteNavigationMessage.Kind.CAMERA -> "Camera"
            null -> return
        }
        event = Field(label, now)
        if (!live) return
        when (message.kind) {
            MviteNavigationMessage.Kind.MANEUVER -> {
                val id = message.maneuver.orEmpty().removePrefix("context_ra_")
                val direction = when (id) {
                    "forward" -> "прямо"
                    "finish" -> "финиш"
                    "boardferry" -> "паром"
                    "turn_left" -> "налево"
                    "turn_right" -> "направо"
                    "hard_turn_left" -> "резко налево"
                    "hard_turn_right" -> "резко направо"
                    "take_left" -> "держитесь левее"
                    "take_right" -> "держитесь правее"
                    "exit_left" -> "съезд налево"
                    "exit_right" -> "съезд направо"
                    "turn_back_left", "turn_back_right" -> "разворот"
                    "in_circular_movement" -> "въезд на круг"
                    "out_circular_movement" -> "съезд с круга"
                    else -> id
                }
                maneuver = Field("Манёвр: $direction, ${meters(message.distanceMeters)} м", now)
            }
            MviteNavigationMessage.Kind.ARRIVAL_TIME -> arrival = Field("Прибытие: ${message.text}", now)
            MviteNavigationMessage.Kind.REMAINING_TIME -> remaining = Field("Осталось: ${message.value} мин", now)
            MviteNavigationMessage.Kind.ROUTE_DISTANCE -> distance = Field("До финиша: ${meters(message.distanceMeters)} м", now)
            MviteNavigationMessage.Kind.ROUTE_ACTIVE -> if (!message.active) clearRoute()
            else -> Unit
        }
    }

    @Synchronized fun text(usbEpoch: Long, current: G?, now: Long, live: Boolean): String {
        if (epoch != usbEpoch) reset()
        val last = envelopeAt ?: return "Данные маршрута: в Kia ещё не поступали"
        val envelope = "Конверт в Kia: ${age(now, last)}"
        if (current == null || current !== grant || event == null) {
            if (grant != null && current !== grant) { grant = null; event = null; clearRoute() }
            return envelope + if (current == null) ". Доступ от адаптера не подтверждён." else ". Ожидание данных для текущего подключения."
        }
        if (!live) clearRoute()
        val fields = listOfNotNull(maneuver, distance, remaining, arrival)
        return (listOf(envelope, "Последнее событие: ${event!!.text} (${age(now, event!!.at)})") +
                fields.map { "${it.text} (${age(now, it.at)})" }).joinToString("\n")
    }

    private fun meters(value: Double) = value.roundToLong().toString()
    private fun age(now: Long, at: Long) = "${((now - at).coerceAtLeast(0L)) / 1000} с назад"
}
