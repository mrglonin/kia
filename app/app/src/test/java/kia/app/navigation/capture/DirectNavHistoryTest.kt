package kia.app.navigation.capture

import org.junit.Assert.*
import org.junit.Test

class DirectNavHistoryTest {
    @Test fun validationPreservesUnknownEventsTemporarilyButLimitsInput() {
        val src = "  {\"event\":\"Future.Synthetic\",\"unknown\":[{\"a\":\"\\\"}\"}]}  "
        assertEquals(src,DirectNavHistory.event(src)?.raw)
        listOf("[]","{}","{\"event\":4}","{\"event\":\"x\"} []",
            "{\"event\":\"x\",\"unknown\":"+"[".repeat(33)+"0"+"]".repeat(33)+"}",
            "{\"event\":\"x\",\"unknown\":\""+"a".repeat(65536)+"\"}").forEach { assertNull(DirectNavHistory.event(it)) }
    }
    @Test fun diagnosticsOnlyRetainNormalizedValuesForOneLiveSession() {
        val h=DirectNavHistory<Any>()
        val session=Any()
        h.keep(session,DirectNavHistory.Event("Дорога","проверка"))
        assertTrue(h.text(session).contains("Дорога — проверка"))
        assertFalse(h.text(Any()).contains("проверка"))
        assertFalse(h.text(session).contains("проверка"))
        h.keep(session, DirectNavHistory.Event("Дорога","новое"))
        assertFalse(h.text(null).contains("новое"))
        assertFalse(h.text(session).contains("новое"))
    }
    @Test fun ageAndLocalScopeProtectAllSessionPaths() {
        val h=DirectNavHistory<Any>(); val session=Any()
        h.keep(session,DirectNavHistory.Event("Локально","макет"),1_500L)
        assertTrue(h.text(session,4_599L).contains("3 с назад"))
        assertFalse(h.text(Any(),4_599L).contains("макет"))
        assertTrue(kia.app.core.NavigationLog.sessionOnly(NavigationSourcePolicy.MODE_DIRECT,""))
        assertTrue(kia.app.core.NavigationLog.sessionOnly(NavigationSourcePolicy.MODE_YANDEX,kia.app.core.model.NavigationState.DIRECT_SOURCE))
        assertFalse(kia.app.core.NavigationLog.sessionOnly(NavigationSourcePolicy.MODE_YANDEX,"yandex"))
    }
}
