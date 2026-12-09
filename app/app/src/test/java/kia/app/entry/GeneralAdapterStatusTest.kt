package kia.app.entry

import kia.app.protocol.adapter.AdapterSessionInfo
import org.junit.Assert.*
import org.junit.Test

class GeneralAdapterStatusTest {
    private fun details(s: AdapterSessionInfo) = GeneralAdapterStatus.details(s, 60_000, 180_000) { it.toString() }

    @Test fun noAdapterOrUnansweredSessionNeverDisplaysOldIdentityOrReceiveTime() {
        val disconnected = AdapterSessionInfo(false, "OLD", "OLD", 40_000)
        val empty = "ID —   ·   Прошивка —   ·   Последний приём —"
        assertEquals(empty, details(disconnected))
        assertEquals(empty, details(AdapterSessionInfo(true)))
        assertEquals("Нет подключения", GeneralAdapterStatus.connection(disconnected, "USB: закрыто"))
    }

    @Test fun currentSessionCanReportIdentityAndFramesIndependently() {
        val first = AdapterSessionInfo(true, uid = "NEW")
        assertEquals("ID NEW   ·   Прошивка —   ·   Последний приём —", details(first))
        assertEquals("ID NEW   ·   Прошивка v2   ·   Последний приём 160000",
            details(first.copy(firmware = "v2", lastRxElapsed = 40_000)))
        assertEquals(details(first), details(first.copy(lastRxElapsed = 70_000)))
        assertEquals("Подключён", GeneralAdapterStatus.connection(first, "USB: запрошено разрешение"))
    }

    @Test fun keepsOperationalFailuresAndPermissionStateDistinct() {
        val s = AdapterSessionInfo(false)
        for ((wire, title) in listOf("ждём разрешение" to "Ожидает доступа Android",
            "не удалось открыть" to "Не удалось открыть адаптер", "чтение остановлено" to "Приём данных остановлен",
            "поток чтения завершился" to "Приём данных остановлен", "переподключение" to "Переподключение",
            "подходящий адаптер не найден" to "Совместимый адаптер не найден",
            "запись остановлена" to "Передача данных остановлена", "ошибка" to "Ошибка подключения"))
            assertEquals(title, GeneralAdapterStatus.connection(s, "USB: $wire"))
    }

    @Test fun findsAdapterAndLeavesUnrelatedMusicAndCanbusSearchAlone() {
        listOf("usb", "usb-адаптер", "адаптер canbus", "uid", "id адаптера", "fw", "rx", "последний приём",
            "прошивка", "состояние", "adapter").forEach { assertTrue(it, GeneralAdapterStatus.isSearchTarget(it)) }
        listOf("canbus", "музыка usb", "usb music", "угол руля", "люк", "источник usb", "bridge").forEach {
            assertFalse(it, GeneralAdapterStatus.isSearchTarget(it))
        }
    }
}
