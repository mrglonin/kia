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
        val grant=Any()
        h.keep(grant,DirectMviteHistory.Event("Дорога","проверка"))
        assertTrue(h.text(grant).contains("Дорога — проверка"))
        assertFalse(h.text(Any()).contains("проверка"))
        assertFalse(h.text(grant).contains("проверка"))
        h.keep(grant, DirectMviteHistory.Event("Дорога","новое"))
        assertFalse(h.text(null).contains("новое"))
        assertFalse(h.text(grant).contains("новое"))
    }
    @Test fun ageAndLocalScopeProtectAllSessionPaths() {
        val h=DirectMviteHistory<Any>(); val grant=Any()
        h.keep(grant,DirectMviteHistory.Event("Локально","макет"),1_500L)
        assertTrue(h.text(grant,4_599L).contains("3 с назад"))
        assertFalse(h.text(Any(),4_599L).contains("макет"))
        assertTrue(kia.app.core.NavigationLog.sessionOnly(NavigationSourcePolicy.MODE_MVITE,""))
        assertTrue(kia.app.core.NavigationLog.sessionOnly(NavigationSourcePolicy.MODE_YANDEX,kia.app.core.model.NavigationState.MVITE_SOURCE))
        assertFalse(kia.app.core.NavigationLog.sessionOnly(NavigationSourcePolicy.MODE_YANDEX,"yandex"))
    }
    @Test fun senderMustBeUniqueExactAndroidIdentity() {
        val nav=MviteSenderPolicy.PACKAGE
        assertTrue(MviteSenderPolicy.sameCaller(123,nav,123,arrayOf(nav)))
        assertFalse(MviteSenderPolicy.sameCaller(-1,nav,123,arrayOf(nav)))
        assertFalse(MviteSenderPolicy.sameCaller(234,nav,123,arrayOf(nav)))
        assertFalse(MviteSenderPolicy.sameCaller(123,null,123,arrayOf(nav)))
        assertFalse(MviteSenderPolicy.sameCaller(123,"other",123,arrayOf(nav)))
        assertFalse(MviteSenderPolicy.sameCaller(123,nav,123,arrayOf(nav,"shared")))
        assertFalse(MviteSenderPolicy.sameCaller(123,nav,123,null))
    }
}
