package kia.app.navigation.capture

import org.junit.Assert.*
import org.junit.Test

class PublisherRouteHistoryTest {
    @Test fun diagnosticsPreserveUnknownEventAndNeverPromoteIt() {
        val state = PublisherRouteHistory()
        assertNull(state.status())
        val raw = """  { "event":"New.Signal", "nested":{"future":true} } """
        state.keep(raw, false)
        assertSame(raw, state.last()!!.payload)
        assertFalse(state.last()!!.verified)
        assertTrue(state.status()!!.contains("только диагностика: 1"))
        state.keep("""{"event":"RouteActive","value":false}""", true)
        assertTrue(state.last()!!.verified)
        assertTrue(state.status()!!.contains("получено: 2"))
    }
}
