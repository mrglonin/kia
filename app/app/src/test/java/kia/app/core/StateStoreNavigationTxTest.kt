package kia.app.core

import kia.app.core.model.NavigationState
import kia.app.core.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class StateStoreNavigationTxTest {
    @Test fun directSessionsAndLegacy411RoutesStayOutOfPersistentLogs() {
        assertTrue(NavigationLog.sessionOnly(AppSettings.NAV_SOURCE_DIRECT, null))
        assertTrue(NavigationLog.sessionOnly(AppSettings.NAV_SOURCE_2GIS, NavigationState.DIRECT_SOURCE))
        assertTrue(NavigationLog.sessionOnly(AppSettings.NAV_SOURCE_2GIS, "yandex_mvite"))
        assertFalse(NavigationLog.sessionOnly(AppSettings.NAV_SOURCE_2GIS, "2gis"))
    }

    @Test fun diagnosticsKeepTheFrameThatIsOnTheClusterNow() {
        val log = "finish direction step=0 dist=2.2km\ntext=Улица\nmaneuver right dist=300.0m\neta distance=900m"
        assertEquals("maneuver right dist=300.0m", lastVisualLine(log))
        assertEquals("finish direction step=4", lastVisualLine("$log\nfinish direction step=4"))
        assertEquals("", lastVisualLine("text=Улица"))
        assertEquals("", lastVisualLine(null))
    }
}
