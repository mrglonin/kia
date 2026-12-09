package kia.app.entry

import kia.app.protocol.adapter.AdapterSessionInfo

/** General settings observes the session owned by the CAN service. No query here opens a USB port. */
internal object GeneralAdapterStatus {
    private val usbTerm = Regex("""(?:^|[^\p{L}\d])(?:usb|uid|id|fw|rx|уид|ид)(?:$|[^\p{L}\d])""", RegexOption.IGNORE_CASE)

    fun isSearchTarget(text: String): Boolean =
        listOf("адаптер", "adapter", "прошив", "firmware", "последний при", "последний кадр", "состояни").any { it in text } ||
            (usbTerm.containsMatchIn(text) && listOf("музык", "music", "источник", "медиа").none { it in text })

    fun connection(session: AdapterSessionInfo, transportStatus: String): String = when {
        session.usbConnected -> "Подключён"
        transportStatus.contains("разрешен", true) -> "Ожидает доступа Android"
        transportStatus.contains("не удалось открыть", true) -> "Не удалось открыть адаптер"
        transportStatus.contains("чтени", true) -> "Приём данных остановлен"
        transportStatus.contains("запись", true) -> "Передача данных остановлена"
        transportStatus.contains("переподключение", true) -> "Переподключение"
        transportStatus.contains("подходящий адаптер не найден", true) -> "Совместимый адаптер не найден"
        transportStatus.contains("ошиб", true) -> "Ошибка подключения"
        else -> "Нет подключения"
    }

    fun details(session: AdapterSessionInfo, elapsed: Long, wallTime: Long, clock: (Long) -> String): String {
        val uid = session.uid?.takeIf { session.usbConnected && it.isNotBlank() } ?: "—"
        val fw = session.firmware?.takeIf { session.usbConnected && it.isNotBlank() } ?: "—"
        val stamp = if (session.usbConnected && session.lastRxElapsed in 1L..elapsed)
            clock(wallTime - (elapsed - session.lastRxElapsed)) else "—"
        return "ID $uid   ·   Прошивка $fw   ·   Последний приём $stamp"
    }
}
