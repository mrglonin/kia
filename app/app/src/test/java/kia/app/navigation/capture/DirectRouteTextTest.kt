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

    @Test fun partialTurnsKeepTheirStreetUntilClearedOrReplaced() {
        val text = DirectRouteText()
        fun turn(sign: String, meters: Int, roadField: String = ""): Boolean {
            val event = """{"event":"Maneuver","sign":"$sign","distance":$meters,"metric":"m"$roadField}"""
            val m = requireNotNull(DirectNavDecoder.read(event)?.base)
            return text.maneuver(m.maneuver, m.distanceMeters.toFloat(), m.text)
        }
        assertFalse(turn("turn_left", 220, ""","nextRoad":"Абая" """))
        assertFalse(turn("turn_left", 180))
        assertEquals("Абая", text.afterRoad)
        assertFalse(turn("turn_left", 183)) // Small position correction; still the same turn.
        assertEquals("Абая", text.afterRoad)
        assertTrue(turn("turn_right", 150))
        assertEquals("", text.afterRoad)
        assertFalse(turn("turn_right", 100, ""","nextRoad":"Мира" """))
        assertFalse(turn("turn_right", 80, ""","nextRoad":null"""))
        assertEquals("", text.afterRoad)
        text.update(null, "Мира")
        assertFalse(turn("turn_right", 72, ""","nextRoad":"" """))
        assertEquals("", text.afterRoad)
    }

    @Test fun repeatedSignAfterPassingTheIntersectionDoesNotInheritItsStreetOrLaneGeometry() {
        val text = DirectRouteText()
        assertFalse(text.maneuver("turn_right", 240f, "Абая"))
        assertFalse(text.maneuver("turn_right", 15f, null))
        assertEquals("Абая", text.afterRoad)
        assertTrue(text.maneuver("turn_right", 180f, null))
        assertEquals("", text.afterRoad)
        text.clear()
        text.update(null, "Мира") // Standalone road update before the first turn.
        assertFalse(text.maneuver("turn_left", 150f, null))
        assertEquals("Мира", text.afterRoad)
    }

    @Test fun laneSignMustBeAheadAndNearTheCurrentManeuver() {
        val sign = DirectRoadHint(true, false, true, 100)
        assertTrue(sign.accompanies(90f))
        assertFalse(sign.accompanies(20f))
        assertFalse(sign.accompanies(0f))
        assertFalse(sign.copy(meters=0).accompanies(30f))
    }
}
