package kia.app.navigation.capture

/** Internal normalized interface. Vendor wire-format details are not part of the public project. */
internal data class DirectRoadHint(val straight: Boolean, val left: Boolean, val right: Boolean, val meters: Int) {
    fun accompanies(maneuverMeters: Float): Boolean =
        meters > 0 && maneuverMeters > 0 && kotlin.math.abs(meters - maneuverMeters) <= kotlin.math.max(35f, maneuverMeters * 0.2f)
}
internal data class DirectNavigationUpdate(
    val label: String,
    val description: String,
    val base: MviteNavigationMessage? = null,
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
internal object MviteDecoder {
    private val installed: NavigationEventDecoder? by lazy {
        try {
            Class.forName("kia.app.navigation.capture.MviteReleaseDecoder")
                .getDeclaredConstructor().newInstance() as NavigationEventDecoder
        } catch (_: ReflectiveOperationException) { null }
    }
    fun read(payload: String): DirectNavigationUpdate? {
        installed?.read(payload)?.let { return it }
        return MviteNavigationMessage.parse(payload)?.let(::describe)
    }

    /** Подписи для отладки к уже разобранному событию. */
    fun describe(base: MviteNavigationMessage): DirectNavigationUpdate? {
        val label = when(base.kind) {
            MviteNavigationMessage.Kind.ROUTE_ACTIVE -> "Маршрут"
            MviteNavigationMessage.Kind.MANEUVER -> "Манёвр"
            MviteNavigationMessage.Kind.EXIT_NUMBER -> "Съезд с кольца"
            MviteNavigationMessage.Kind.ROUTE_DISTANCE -> "До финиша"
            MviteNavigationMessage.Kind.REMAINING_TIME -> "В пути"
            MviteNavigationMessage.Kind.ARRIVAL_TIME -> "Прибытие"
            MviteNavigationMessage.Kind.SPEED_LIMIT -> "Ограничение"
            MviteNavigationMessage.Kind.OVERSPEED -> "Превышение"
            MviteNavigationMessage.Kind.CAMERA -> "Камера"
            null -> return null
        }
        val description = when(base.kind) {
            MviteNavigationMessage.Kind.ROUTE_ACTIVE -> if (base.active) "активен" else "завершён"
            MviteNavigationMessage.Kind.MANEUVER -> listOfNotNull(base.maneuver?.removePrefix("context_ra_"),
                "${base.distanceMeters.toLong()} м",base.text?.takeIf { it.isNotBlank() }).joinToString(" · ")
            MviteNavigationMessage.Kind.EXIT_NUMBER -> if (base.value > 0) base.value.toString() else "нет"
            MviteNavigationMessage.Kind.ROUTE_DISTANCE -> "${base.distanceMeters.toLong()} м"
            MviteNavigationMessage.Kind.REMAINING_TIME, MviteNavigationMessage.Kind.ARRIVAL_TIME -> base.text.orEmpty()
            MviteNavigationMessage.Kind.SPEED_LIMIT -> "${base.value} км/ч"
            MviteNavigationMessage.Kind.OVERSPEED -> if (base.active) "есть" else "нет"
            MviteNavigationMessage.Kind.CAMERA -> base.text.orEmpty().ifBlank { "нет" }
            null -> return null
        }
        return DirectNavigationUpdate(label, description, base)
    }
}
