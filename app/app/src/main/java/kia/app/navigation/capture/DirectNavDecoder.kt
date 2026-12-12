package kia.app.navigation.capture

/** Подсказка о перекрёстке, которую можно показать вместе с ближайшим манёвром. */
internal data class DirectRoadHint(val straight: Boolean, val left: Boolean, val right: Boolean, val meters: Int) {
    fun accompanies(maneuverMeters: Float): Boolean =
        meters > 0 && maneuverMeters > 0 && kotlin.math.abs(meters - maneuverMeters) <= kotlin.math.max(35f, maneuverMeters * 0.2f)
}

/** Данные для приборки и диагностики после разбора события выбранным декодером. */
internal data class DirectNavigationUpdate(
    val label: String,
    val description: String,
    val base: DirectNavigationMessage? = null,
    val speedKmh: Int? = null,
    val road: DirectRoadHint? = null,
    val replaceRoad: Boolean = false,
    val replaceSignal: Boolean = false,
    val panelStatus: String? = null,
    val afterRoad: String? = null,
    val diagnosticDescription: String = description,
    val ynk: YnkUpdate? = null,
)

internal interface NavigationEventDecoder {
    fun read(payload: String): DirectNavigationUpdate?
}

/** Внутренний путь для разобранных сообщений. Внешний декодер сохраняет строковый API. */
internal interface DirectPacketDecoder : NavigationEventDecoder {
    fun read(packet: DirectNavPacket): DirectNavigationUpdate?
}

/** Общие сообщения о манёврах, времени, расстоянии и скорости. */
internal object DirectNavDecoder : DirectPacketDecoder {
    override fun read(payload: String): DirectNavigationUpdate? =
        DirectNavigationMessage.parse(payload)?.let(::describe)

    override fun read(packet: DirectNavPacket): DirectNavigationUpdate? =
        DirectNavigationMessage.fromPacket(packet)?.let(::describe)

    /** Подписи для отладки к уже разобранному событию. */
    internal fun describe(base: DirectNavigationMessage): DirectNavigationUpdate? {
        val label = when(base.kind) {
            DirectNavigationMessage.Kind.ROUTE_ACTIVE -> "Маршрут"
            DirectNavigationMessage.Kind.MANEUVER -> "Манёвр"
            DirectNavigationMessage.Kind.EXIT_NUMBER -> "Съезд с кольца"
            DirectNavigationMessage.Kind.ROUTE_DISTANCE -> "До финиша"
            DirectNavigationMessage.Kind.REMAINING_TIME -> "В пути"
            DirectNavigationMessage.Kind.ARRIVAL_TIME -> "Прибытие"
            DirectNavigationMessage.Kind.SPEED_LIMIT -> "Ограничение"
            DirectNavigationMessage.Kind.OVERSPEED -> "Превышение"
            DirectNavigationMessage.Kind.CAMERA -> "Камера"
            null -> return null
        }
        val description = when(base.kind) {
            DirectNavigationMessage.Kind.ROUTE_ACTIVE -> if (base.active) "активен" else "завершён"
            DirectNavigationMessage.Kind.MANEUVER -> listOfNotNull(base.maneuver?.removePrefix("context_ra_"),
                "${base.distanceMeters.toLong()} м",base.text?.takeIf { it.isNotBlank() }).joinToString(" · ")
            DirectNavigationMessage.Kind.EXIT_NUMBER -> if (base.value > 0) base.value.toString() else "нет"
            DirectNavigationMessage.Kind.ROUTE_DISTANCE -> "${base.distanceMeters.toLong()} м"
            DirectNavigationMessage.Kind.REMAINING_TIME, DirectNavigationMessage.Kind.ARRIVAL_TIME -> base.text.orEmpty()
            DirectNavigationMessage.Kind.SPEED_LIMIT -> "${base.value} км/ч"
            DirectNavigationMessage.Kind.OVERSPEED -> if (base.active) "есть" else "нет"
            DirectNavigationMessage.Kind.CAMERA -> base.text.orEmpty().ifBlank { "нет" }
            null -> return null
        }
        return DirectNavigationUpdate(label, description, base)
    }
}
