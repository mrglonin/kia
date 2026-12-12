package kia.app.core

import org.junit.Assert.assertEquals
import org.junit.Test

class StateStoreNavigationTxTest {
    @Test fun diagnosticsKeepTheFrameThatIsOnTheClusterNow() {
        val log = "finish direction step=0 dist=2.2km\ntext=Улица\nmaneuver right dist=300.0m\neta distance=900m"
        assertEquals("maneuver right dist=300.0m", lastVisualLine(log))
        assertEquals("finish direction step=4", lastVisualLine("$log\nfinish direction step=4"))
        assertEquals("", lastVisualLine("text=Улица"))
        assertEquals("", lastVisualLine(null))
    }
}
