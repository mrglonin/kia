package kia.app.navigation.capture

import kia.app.navigation.domain.DirectRouteText
import org.junit.Assert.*
import org.junit.Test

class DirectRouteTextTest {
    @Test fun separateModesDoNotTreatInstructionsAsAStreetOrAFinishAddress() {
        val text = DirectRouteText()
        assertTrue(text.update("Держитесь правее", "Тестовая улица"))
        assertFalse(text.update("Держитесь правее", null))
        assertEquals("Держитесь правее", text.forMode(0,"50","8 км"))
        assertEquals("Тестовая улица", text.forMode(1,"50","8 км"))
        assertEquals("8 км", text.forMode(2,"50","8 км"))
        assertEquals("50", text.forMode(3,"50","8 км"))
        assertTrue(text.update("", null))
        assertEquals("Тестовая улица", text.forMode(0,"","8 км"))
        assertTrue(text.update(null, ""))
        assertEquals("8 км", text.forMode(0,"","8 км"))
        assertEquals("", text.forMode(1,"",""))
        text.update("Тест", "Улица")
        text.clear()
        assertEquals("", text.forMode(0,"",""))
        assertEquals("", text.forMode(1,"",""))
    }

    @Test fun laneSignMustBeAheadAndNearTheCurrentManeuver() {
        val sign = DirectRoadHint(true, false, true, 100)
        assertTrue(sign.accompanies(90f))
        assertFalse(sign.accompanies(20f))
        assertFalse(sign.accompanies(0f))
        assertFalse(sign.copy(meters=0).accompanies(30f))
    }
}
