package kia.app.navigation.capture

import org.json.JSONObject

/** Verified on the Sportage QL with the 423 parking examples. Only an enriched YNK maneuver uses these. */
enum class YnkTbtIcon(val glyph: Int) {
    FORK_L(0x91), FORK_R(0x90),
    IN_L(0xA2), IN_C(0xA0), IN_R(0xA1),
    OUT_L(0xA5), OUT_C(0xA3), OUT_R(0xA4),
    OVER_L(0x58), OVER_R(0x57), SIDE_OVER_L(0x52), SIDE_OVER_R(0x51),
    UNDER_L(0x5B), UNDER_R(0x5A), SIDE_UNDER_L(0x55), SIDE_UNDER_R(0x54),
    CIRCLE_R(0x63), CIRCLE_FR(0x64), CIRCLE_F(0x66), CIRCLE_FL(0x68), CIRCLE_L(0x69),
    TOLL(0xB2), REST(0xB7);

    companion object {
        private val bridgeSide = setOf("дублёр эстакады", "дублер эстакады", "дублёр моста", "дублер моста", "overpass side road")
        private val tunnelSide = setOf("дублёр тоннеля", "дублер тоннеля", "дублёр туннеля", "дублер туннеля", "underpass side road")
        private val toll = setOf("пункт взимания платы", "пункт оплаты", "пвп", "toll plaza", "toll gate", "ақы алу пункті")
        private val rest = setOf("зона отдыха", "площадка отдыха", "rest area", "демалыс алаңы")
        private val left = setOf("SLIGHT_LEFT", "FORK_LEFT")
        private val right = setOf("SLIGHT_RIGHT", "FORK_RIGHT")

        internal fun read(sign: String?, road: String?, json: JSONObject): YnkTbtIcon? {
            val action = json.opt("action") as? String
            // Exit number alone says nothing about the angle, especially on asymmetric circles.
            if (sign == "context_ra_in_circular_movement") {
                if (action != "ENTER_ROUNDABOUT") return null
                val angle = DirectNavigationMessage.integerInRange(json.opt("roundaboutAngle") as? Number, 0, 359)
                return when (angle) {
                    in 68..112 -> CIRCLE_R
                    in 113..157 -> CIRCLE_FR
                    in 158..202 -> CIRCLE_F
                    in 203..247 -> CIRCLE_FL
                    in 248..292 -> CIRCLE_L
                    else -> null
                }
            }
            // The actual instruction owns the side. Never turn a normal turn into a ramp.
            val side = when (sign) {
                "context_ra_forward" -> if (action == null || action == "STRAIGHT") 0 else return null
                "context_ra_take_left" -> if (action in left) -1 else return null
                "context_ra_take_right" -> if (action in right) 1 else return null
                "context_ra_exit_left" -> if (action == null || action == "EXIT_LEFT") -1 else return null
                "context_ra_exit_right" -> if (action == null || action == "EXIT_RIGHT") 1 else return null
                else -> return null
            }
            val name = road?.trim()?.lowercase()
            val entry = json.opt("highwayEntry") == true
            val exit = json.opt("highwayExit") == true
            if (entry && exit) return null
            val landmarks = json.optJSONArray("landmarks")
            var bridge = false
            var tunnel = false
            var frontage = false
            if (landmarks != null) for (i in 0 until landmarks.length()) {
                when (landmarks.optString(i)) {
                    "TO_BRIDGE" -> bridge = true
                    "INTO_TUNNEL" -> tunnel = true
                    "TO_FRONTAGE_ROAD" -> frontage = true
                }
            }
            if (bridge && tunnel || frontage && (bridge || tunnel)) return null
            if (frontage && side != 0) {
                if (name in bridgeSide) return if (side < 0) SIDE_OVER_L else SIDE_OVER_R
                if (name in tunnelSide) return if (side < 0) SIDE_UNDER_L else SIDE_UNDER_R
            }
            if (bridge) return if (side > 0) OVER_R else OVER_L
            if (tunnel) return if (side > 0) UNDER_R else UNDER_L
            if (sign == "context_ra_exit_left" || sign == "context_ra_exit_right") {
                return if (entry) null else if (side < 0) OUT_L else OUT_R
            }
            if (entry) return when (side) { -1 -> IN_L; 1 -> IN_R; else -> IN_C }
            if (exit) return when (side) { -1 -> OUT_L; 1 -> OUT_R; else -> OUT_C }
            if (side == 0 && !frontage) {
                if (name in toll) return TOLL
                if (name in rest) return REST
            }
            return when (action) {
                "FORK_LEFT" -> FORK_L
                "FORK_RIGHT" -> FORK_R
                else -> null
            }
        }
    }
}
