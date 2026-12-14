package kia.app.navigation.domain

import kia.app.navigation.capture.YnkDecoder
import kia.app.navigation.capture.YnkHookReceiver
import kia.app.navigation.capture.YnkUpdate
import org.junit.Assert.*
import org.junit.Test

class YnkTbtGuideTest {
    private val guide = YnkTbtGuide()
    private val left = """[{"type":"left90","isHighlighted":true}]"""
    private val straight = """[{"type":"straightahead"}]"""
    private val right = """[{"type":"right90","isHighlighted":true}]"""
    private val turn = """{"kind":"maneuver","sign":"turn_left","dist":110}"""
    private val after = """{"kind":"maneuver","sign":"turn_right","dist":193}"""

    private fun update(event: String, items: String, at: Long = 100): YnkUpdate {
        val payload = """{"event":"$event","items":[$items]}"""
        return requireNotNull(YnkDecoder.read(payload)?.ynk).also { guide.update(it, at) }
    }

    private fun sign(lanes: String, recommended: String = "left", maneuver: String = "turn_left",
                     meters: Int = 90, gap: Int = 20) =
        """{"dist":$meters,"distToManeuver":$gap,"forManeuver":"$maneuver",
            "allowed":["straight","left","right"],"recommended":["$recommended"],"lanes":[$lanes]}"""

    private fun text(main: String = "turn_left", meters: Float = 110f, limit: Int = 150, at: Long = 110) =
        guide.text("context_ra_$main", meters, limit, at)

    @Test fun physicalLanesCountedFromLeftNotByAvailableDirections() {
        update("Lanes", sign("$left,$straight,$straight"))
        assertEquals("Левая из 3 полос", text())
        update("Lanes", sign("$straight,$left,$straight"))
        assertEquals("Средняя из 3 полос", text())
        update("Lanes", sign("$straight,$straight,$right", "right", "turn_right"))
        assertEquals("Правая из 3 полос", text("turn_right"))
        update("Lanes", sign("$straight,$left,$left,$straight"))
        assertEquals("Полосы 2,3 из 4 слева", text())
        update("Lanes", sign("$left,$straight,$left,$straight"))
        assertEquals("Полосы 1,3 из 4 слева", text())
    }

    @Test fun modHookLayerKindsAndHighlightedAnglesKeepThePhysicalIndex() {
        for ((kind, direction, action) in listOf(
            Triple("left45", "left_slight", "take_left"),
            Triple("right45", "right_slight", "exit_right"),
            Triple("left135", "left_sharp", "hard_turn_left"),
            Triple("right135", "right_sharp", "hard_turn_right"),
            Triple("left180", "uturn_left", "turn_back_left"),
            Triple("right180", "uturn_right", "turn_back_right"),
            Triple("leftfromright", "left", "turn_left"),
            Triple("rightshift", "right", "take_right"),
            Triple("straightahead", "straight", "forward"),
        )) {
            val lane = """[{"type":"$kind","view":"large","isHighlighted":true},
                {"type":"right90","view":"large"}]"""
            val special = """[{"type":"BUS_LANE","view":"large"}]"""
            val item = sign("$straight,$lane,$special", direction, action)
                .replace(""""allowed":["straight","left","right"]""", """"allowed":["straight","$direction","right"]""")
            update("Lanes", item)
            assertEquals(kind, "Средняя из 3 полос", text(action))
        }
    }

    @Test fun onlyExplicitConsistentHighlightsAndNoReservedLane() {
        for (layers in listOf(
            "$straight,$straight", "$left,$left", "$right,$straight",
            """[{"type":"left90","isHighlighted":true},{"type":"BUS_LANE"}],$straight""",
            """[{"type":"TRAM_LANE","isHighlighted":true}],$straight""",
            """[{"type":"left90","isHighlighted":"true"}],$straight""",
        )) {
            update("Lanes", sign(layers))
            assertNull(layers, text())
        }
        update("Lanes", sign("$left,$straight", "right"))
        assertNull(text())
        update("Lanes", sign("$left,$straight", "left", "turn_right"))
        assertNull(text("turn_right"))
    }

    @Test fun adjacentLaneSignDoesNotGiveAnInstructionForTheMainTurn() {
        val closer = sign("""[{"type":"straightahead","isHighlighted":true}],$straight""",
            "straight", meters = 15, gap = 95)
        val farther = sign("$left,$straight")
        for (items in listOf("$closer,$farther", "$farther,$closer")) {
            val state = update("Lanes", items)
            assertNull(text())
            assertEquals("context_ra_forward", state.laneSign?.maneuver)
        }
    }

    @Test fun nextInstructionUsesGapFromFirstTurnRoundedToTenNotDistanceFromCar() {
        assertTrue("Ahead" in YnkHookReceiver.FORWARD)
        assertFalse(YnkHookReceiver.acceptsRouteData("Ahead", "REROUTING", 1, 2))
        assertTrue(YnkHookReceiver.acceptsRouteData("Ahead", "ACTIVE", 1, 2))
        update("Ahead", """$turn,{"kind":"light","dist":155},$after""")
        assertEquals("Затем направо 80 м", text())
        assertNull(text(main = "turn_right"))
        assertNull(text(meters = 50f))
        assertNull(text(limit = 100))
        assertNull(text(meters = Float.NaN))
        update("Ahead", "$turn," + after.replace("193", "310"))
        assertNull(text())
        assertEquals("Затем направо 200 м", text(limit = 200))
    }

    @Test fun laneOverridesThenYieldsToSecondTurnWithoutMixingTimestamps() {
        update("Lanes", sign("$left,$straight,$straight"))
        update("Ahead", "$turn,$after")
        assertEquals("Левая из 3 полос", text())
        update("Lanes", "")
        assertEquals("Затем направо 80 м", text())
        assertNull(text(at = 40_101L))
        update("Ahead", "")
        assertNull(text())
        update("Lanes", sign("$left,$straight"))
        guide.clear()
        assertNull(text())
    }

    @Test fun unknownOrOutOfOrderTurnsAreNotSkippedOrGuessed() {
        for (items in listOf(
            turn, "$after,$turn", "$turn,$turn", "$turn,{},$after",
            """$turn,{"kind":"maneuver","sign":null,"dist":145},$after""",
            """$turn,{"kind":"maneuver","sign":"take_right","dist":"180"}""",
        )) assertNull(items, update("Ahead", items).aheadCue)
    }
}
