package kia.app.navigation.capture

/** Только mVite. Расширенные события декодирует подключаемый модуль издателя. */
internal object MviteDecoder : DirectPacketDecoder {
    const val ACTION = "ssa.labs.monjaro.YN_HOOK"

    private val installed: NavigationEventDecoder? by lazy {
        try {
            Class.forName("kia.app.navigation.capture.MviteReleaseDecoder")
                .getDeclaredConstructor().newInstance() as NavigationEventDecoder
        } catch (_: ReflectiveOperationException) { null }
    }

    override fun read(payload: String): DirectNavigationUpdate? {
        installed?.read(payload)?.let { return it }
        return DirectNavDecoder.read(payload)
    }

    override fun read(packet: DirectNavPacket): DirectNavigationUpdate? =
        installed?.read(packet.raw) ?: DirectNavDecoder.read(packet)
}

/**
 * Адаптер исходного API для отдельно поставляемого декодера mVite.
 * Kotlin typealias не разрешает обращение к вложенному Kind.
 * Общий код работает с [DirectNavigationMessage] напрямую.
 */
internal object MviteNavigationMessage {
    object Kind {
        val EXIT_NUMBER = DirectNavigationMessage.Kind.EXIT_NUMBER
        val REMAINING_TIME = DirectNavigationMessage.Kind.REMAINING_TIME
    }

    operator fun invoke(
        kind: DirectNavigationMessage.Kind?,
        maneuver: String?,
        distanceMeters: Double,
        text: String?,
        value: Int,
        active: Boolean,
    ) = DirectNavigationMessage(kind, maneuver, distanceMeters, text, value, active)

    fun roadText(raw: Any?) = DirectNavigationMessage.roadText(raw)
    fun distanceInMeters(raw: Any?, metric: Any?) = DirectNavigationMessage.distanceInMeters(raw, metric)
}
