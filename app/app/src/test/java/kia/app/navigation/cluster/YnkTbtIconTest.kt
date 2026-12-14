package kia.app.navigation.cluster

import kia.app.navigation.capture.DirectNavDecoder
import kia.app.navigation.capture.YnkDecoder
import kia.app.navigation.capture.YnkTbtIcon
import kia.app.protocol.adapter.AdapterProtocol
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class YnkTbtIconTest {
    private fun payload(sign: String, action: String? = null, road: String? = null, landmark: String? = null,
                        flags: Map<String, Any> = emptyMap()): String {
        val obj = JSONObject().put("event", "Maneuver").put("sign", sign).put("distance", 300).put("metric", "м")
        action?.let { obj.put("action", it) }
        road?.let { obj.put("nextRoad", it) }
        landmark?.let { obj.put("landmarks", org.json.JSONArray().put(it)) }
        flags.forEach { (k, v) -> obj.put(k, v) }
        return obj.toString()
    }

    @Test fun everyEnrichedIconCanBeSelectedAndOnlyChangesTbtGlyph() {
        val seen = mutableSetOf<YnkTbtIcon>()
        val output = TbtNavigationOutput()
        fun check(want: String, raw: String) {
            val m = requireNotNull(YnkDecoder.read(raw)?.base)
            val icon = requireNotNull(m.tbtIcon) { raw }
            assertEquals(want, icon.name)
            seen.add(icon)
            assertNull(DirectNavDecoder.read(raw)?.base?.tbtIcon)
            output.select(m.maneuver, icon)
            for ((distance, km) in listOf(300f to false, 1.2f to true)) {
                val frame = output.maneuver(m.maneuver, distance, km, 4)!!
                val base = AdapterProtocol.maneuver(m.maneuver, distance, km, true, 4)!!
                assertEquals(icon.glyph, frame[5].toInt() and 255)
                assertArrayEquals(base.copyOfRange(6, 13), frame.copyOfRange(6, 13))
                assertTrue(AdapterProtocol.validChecksum(frame))
            }
        }
        for ((angle, side) in listOf(90 to "R", 135 to "FR", 180 to "F", 225 to "FL", 270 to "L")) {
            check("CIRCLE_$side", payload("in_circular_movement", "ENTER_ROUNDABOUT", flags = mapOf("roundaboutAngle" to angle)))
        }
        for ((direction, side) in listOf("LEFT" to "L", "RIGHT" to "R")) {
            val sign = "take_" + direction.lowercase()
            val action = "FORK_$direction"
            check("FORK_$side", payload(sign, action))
            check("IN_$side", payload(sign, action, flags = mapOf("highwayEntry" to true)))
            check("OUT_$side", payload("exit_" + direction.lowercase(), "EXIT_$direction"))
            check("OVER_$side", payload(sign, action, landmark = "TO_BRIDGE"))
            check("UNDER_$side", payload(sign, action, landmark = "INTO_TUNNEL"))
            check("SIDE_UNDER_$side", payload(sign, action, "Дублёр тоннеля", "TO_FRONTAGE_ROAD"))
            check("SIDE_OVER_$side", payload(sign, action, "Дублёр моста", "TO_FRONTAGE_ROAD"))
        }
        check("IN_C", payload("forward", "STRAIGHT", flags = mapOf("highwayEntry" to true)))
        check("OUT_C", payload("forward", "STRAIGHT", flags = mapOf("highwayExit" to true)))
        check("TOLL", payload("forward", "STRAIGHT", "Пункт взимания платы"))
        check("REST", payload("forward", "STRAIGHT", "Зона отдыха"))
        assertEquals(YnkTbtIcon.entries.toSet(), seen)
    }

    @Test fun noGuessingFromExitNumberAmbiguousRoadOrOtherTurn() {
        for (s in listOf(
            payload("in_circular_movement", "ENTER_ROUNDABOUT", flags = mapOf("exitNumber" to 1)),
            payload("in_circular_movement", "ENTER_ROUNDABOUT", flags = mapOf("roundaboutAngle" to 15)),
            payload("forward", "STRAIGHT", "Улица Зона отдыха"),
            payload("turn_left", "LEFT", "ПВП", "TO_BRIDGE"),
            payload("take_right", "FORK_LEFT"),
            payload("take_right", "SLIGHT_RIGHT", landmark = "AFTER_BRIDGE"),
            payload("take_right", "SLIGHT_RIGHT", landmark = "TO_FRONTAGE_ROAD"),
            payload("forward", "STRAIGHT", flags = mapOf("highwayEntry" to true, "highwayExit" to true)),
            payload("take_left")
        )) assertNull(s, requireNotNull(YnkDecoder.read(s)?.base).tbtIcon)
        val out = TbtNavigationOutput()
        assertTrue(out.select("context_ra_take_left", YnkTbtIcon.FORK_L))
        assertFalse(out.select("context_ra_take_left", YnkTbtIcon.FORK_L))
        assertEquals(0x43, out.maneuver("context_ra_turn_right", 200f, false, 4)!![5].toInt())
        assertTrue(out.select(null, null))
        assertEquals(0x47, out.maneuver("context_ra_take_left", 200f, false, 4)!![5].toInt())
    }
}
