package kia.app.diagnostics

import org.junit.Assert.*
import org.junit.Test

class CrashReportsTest {
    @Test fun keepsTheCodeLocationAndDropsTextThatMayHoldUserData() {
        val error = IllegalStateException("улица PRIVATE-STREET 12", NoClassDefFoundError("android/window/OnBackInvokedCallback"))
        val lines = CrashReports.describe("crash thread=main uptime_ms=120", error)
        val text = lines.joinToString("\n")
        assertFalse(text.contains("PRIVATE"))
        assertTrue(text.contains("error java.lang.IllegalStateException"))
        assertTrue(text.contains("cause java.lang.NoClassDefFoundError: android/window/OnBackInvokedCallback"))
        assertTrue(text.contains("at kia.app.diagnostics.CrashReportsTest."))
        assertTrue(lines.size <= 90 && lines.all { it.length <= 150 && it.all { c -> c in ' '..'~' } })
    }

    @Test fun hugeAndCyclicErrorsStaySmall() {
        val a = RuntimeException("a"); val b = RuntimeException("b", a); a.initCause(b)
        assertTrue(CrashReports.describe("crash", a).size <= 90)
        fun deep(n: Int): Throwable = if (n == 0) NullPointerException("ы".repeat(5000)) else RuntimeException(deep(n - 1))
        val lines = CrashReports.describe("crash", deep(40))
        val report = CrashReports.report("12345678-1234-43ab-b678-123456789abc", "23.49-sunroof (403)", 29, lines)
        assertTrue(report.toString().toByteArray().size < SupportReport.MAX_BYTES)
    }

    @Test fun hasExactlyTheFieldsOfTheManualReport() {
        val id = "12345678-1234-43ab-b678-123456789abc"
        val manual = SupportReport.assemble("general", id, kia.app.protocol.adapter.AdapterSessionInfo(true, "01ABCDEF23456789ABCDEF01", null),
            "1 (1)", 35, false, false)
        val crash = CrashReports.report(id, "1 (1)", 35, listOf("crash"))
        assertEquals(manual.keys().asSequence().toSet(), crash.keys().asSequence().toSet())
        assertTrue(crash.isNull("adapter_uid"))
    }
}
