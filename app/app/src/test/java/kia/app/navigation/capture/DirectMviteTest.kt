package kia.app.navigation.capture

import org.junit.Assert.*
import org.junit.Test

class DirectMviteTest {
    @Test fun validationPreservesUnknownEventsTemporarilyButLimitsInput() {
        val src = "  {\"event\":\"Future.Synthetic\",\"unknown\":[{\"a\":\"\\\"}\"}]}  "
        assertEquals(src,DirectMviteHistory.event(src)?.raw)
        listOf("[]","{}","{\"event\":4}","{\"event\":\"x\"} []",
            "{\"event\":\"x\",\"unknown\":"+"[".repeat(33)+"0"+"]".repeat(33)+"}",
            "{\"event\":\"x\",\"unknown\":\""+"a".repeat(65536)+"\"}").forEach { assertNull(DirectMviteHistory.event(it)) }
    }
    @Test fun diagnosticsOnlyRetainNormalizedValuesForOneLiveSession() {
        val h=DirectMviteHistory<Any>()
        val session=Any()
        h.keep(session,DirectMviteHistory.Event("Дорога","проверка"))
        assertTrue(h.text(session).contains("Дорога — проверка"))
        assertFalse(h.text(Any()).contains("проверка"))
        assertFalse(h.text(session).contains("проверка"))
        h.keep(session, DirectMviteHistory.Event("Дорога","новое"))
        assertFalse(h.text(null).contains("новое"))
        assertFalse(h.text(session).contains("новое"))
    }
    @Test fun ageAndLocalScopeProtectAllSessionPaths() {
        val h=DirectMviteHistory<Any>(); val session=Any()
        h.keep(session,DirectMviteHistory.Event("Локально","макет"),1_500L)
        assertTrue(h.text(session,4_599L).contains("3 с назад"))
        assertFalse(h.text(Any(),4_599L).contains("макет"))
        assertTrue(kia.app.core.NavigationLog.sessionOnly(NavigationSourcePolicy.MODE_MVITE,""))
        assertTrue(kia.app.core.NavigationLog.sessionOnly(NavigationSourcePolicy.MODE_YANDEX,kia.app.core.model.NavigationState.MVITE_SOURCE))
        assertFalse(kia.app.core.NavigationLog.sessionOnly(NavigationSourcePolicy.MODE_YANDEX,"yandex"))
    }
}
