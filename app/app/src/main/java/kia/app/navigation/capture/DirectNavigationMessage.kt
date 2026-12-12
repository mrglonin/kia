package kia.app.navigation.capture

import java.math.BigDecimal
import java.util.Locale
import java.util.regex.Pattern
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** События прямой навигации с одинаковыми полями у разных поставщиков. */
@kotlin.jvm.JvmRecord
data class DirectNavigationMessage(
    val kind: Kind?,
    val maneuver: String?,
    val distanceMeters: Double,
    val text: String?,
    val value: Int,
    val active: Boolean,
) {
    enum class Kind {
        ROUTE_ACTIVE,
        MANEUVER,
        EXIT_NUMBER,
        ROUTE_DISTANCE,
        REMAINING_TIME,
        ARRIVAL_TIME,
        SPEED_LIMIT,
        OVERSPEED,
        CAMERA,
    }

    companion object {
        private const val MAX_PAYLOAD_CHARS: Int = 4096
        private const val MAX_JSON_DEPTH: Int = 8
        private const val MAX_ROAD_CODE_POINTS: Int = 160
        private const val MAX_DISTANCE_METERS: Long = 100_000_000L
        private val MANEUVER_PREFIX: String = "context_ra_"
        private val ROAD_CONTROLS: Pattern? = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]+")
        private val CAMERA_DISTANCE: Pattern? =
            Pattern.compile("([0-9]{1,7}(?:[.,][0-9]{1,4})?)[ \\p{Zs}]*(km|км|m|м)")

        @JvmStatic
        fun parse(payload: String?): DirectNavigationMessage? {
            if (
                payload == null ||
                    payload.length > DirectNavigationMessage.MAX_PAYLOAD_CHARS ||
                    payload.indexOf('\u0000') >= 0
            )
                return null
            val input = payload.trim()
            if (
                !input.startsWith("{") ||
                    !input.endsWith("}") ||
                    !DirectNavigationMessage.hasBoundedNesting(input)
            )
                return null

            try {
                val tokens: JSONTokener = JSONTokener(input)
                val event = tokens.nextValue() as? JSONObject ?: return null
                if (tokens.nextClean() != '\u0000') {
                    return null
                }
                val name = event.opt("event") as? String ?: return null

                return when (name) {
                    "RouteActive" -> DirectNavigationMessage.booleanEvent(Kind.ROUTE_ACTIVE, event)
                    "Maneuver" -> DirectNavigationMessage.maneuverEvent(event)
                    "Maneuver.ExitNumber" ->
                        DirectNavigationMessage.integerEvent(Kind.EXIT_NUMBER, event, -1, 99)
                    "Eta.DistanceLeft" -> DirectNavigationMessage.routeDistance(event)
                    "Eta.TimeLeft" ->
                        DirectNavigationMessage.timeEvent(Kind.REMAINING_TIME, event, 999)
                    "Eta.ArrivalTime" ->
                        DirectNavigationMessage.timeEvent(Kind.ARRIVAL_TIME, event, 23)
                    "SpeedLimit" ->
                        DirectNavigationMessage.integerEvent(Kind.SPEED_LIMIT, event, 0, 255)
                    "SpeedLimit.Alarm" -> DirectNavigationMessage.booleanEvent(Kind.OVERSPEED, event)
                    "Camera" -> DirectNavigationMessage.cameraEvent(event)
                    else -> null
                }
            } catch (ignored: JSONException) {
                return null
            }
        }

        private fun maneuverEvent(event: JSONObject): DirectNavigationMessage? {
            val sign = event.opt("sign") as? String ?: return null
            val name =
                if (sign.startsWith(DirectNavigationMessage.MANEUVER_PREFIX))
                    sign.substring(DirectNavigationMessage.MANEUVER_PREFIX.length)
                else sign
            val maneuver =
                when (name) {
                    "forward",
                    "finish",
                    "boardferry",
                    "turn_left",
                    "turn_right",
                    "hard_turn_left",
                    "hard_turn_right",
                    "take_left",
                    "take_right",
                    "exit_left",
                    "exit_right",
                    "turn_back_left",
                    "turn_back_right",
                    "in_circular_movement",
                    "out_circular_movement" -> DirectNavigationMessage.MANEUVER_PREFIX + name
                    else -> ""
                }
            val distance: Double =
                DirectNavigationMessage.distanceInMeters(event.opt("distance"), event.opt("metric"))
            if (maneuver.isEmpty() || !java.lang.Double.isFinite(distance)) return null

            return DirectNavigationMessage(
                Kind.MANEUVER,
                maneuver,
                distance,
                when (val road = event.opt("nextRoad")) {
                    is String -> roadText(road)
                    JSONObject.NULL -> if (event.has("nextRoad")) "" else null
                    else -> null
                },
                0,
                false,
            )
        }

        private fun routeDistance(event: JSONObject): DirectNavigationMessage? {
            val distance: Double =
                DirectNavigationMessage.distanceInMeters(event.opt("value"), event.opt("metric"))
            return if (java.lang.Double.isFinite(distance))
                DirectNavigationMessage(Kind.ROUTE_DISTANCE, "", distance, "", 0, false)
            else null
        }

        private fun booleanEvent(kind: Kind?, event: JSONObject): DirectNavigationMessage? {
            val active = when (val raw = event.opt("value")) {
                is Boolean -> raw
                is String -> when {
                    raw.equals("true", ignoreCase = true) -> true
                    raw.equals("false", ignoreCase = true) -> false
                    else -> return null
                }
                else -> return null
            }
            return DirectNavigationMessage(kind, "", 0.0, "", 0, active)
        }

        private fun integerEvent(
            kind: Kind?,
            event: JSONObject,
            min: Int,
            max: Int,
        ): DirectNavigationMessage? {
            val value: Int? = DirectNavigationMessage.integerInRange(event.opt("value"), min, max)
            if (value == null) return null
            return DirectNavigationMessage(kind, "", 0.0, "", value, false)
        }

        private fun timeEvent(
            kind: Kind?,
            event: JSONObject,
            maxHour: Int,
        ): DirectNavigationMessage? {
            val hour: Int? = DirectNavigationMessage.integerInRange(event.opt("hour"), 0, maxHour)
            val minute: Int? = DirectNavigationMessage.integerInRange(event.opt("minute"), 0, 59)
            if (hour == null || minute == null) return null
            val time = String.format(Locale.ROOT, "%02d:%02d", hour, minute)
            return DirectNavigationMessage(kind, "", 0.0, time, hour * 60 + minute, false)
        }

        private fun cameraEvent(event: JSONObject): DirectNavigationMessage? {
            val action = event.opt("action") as? String ?: return null
            if (action.equals("hide"))
                return DirectNavigationMessage(Kind.CAMERA, "", 0.0, "", 0, false)
            if (action != "show" && action != "update") return null
            val rawDistance = event.opt("dist") as? String ?: return null

            val match = DirectNavigationMessage.CAMERA_DISTANCE!!.matcher(rawDistance.trim())
            if (!match.matches()) return null
            val number: Double = java.lang.Double.parseDouble(match.group(1).replace(',', '.'))
            val unit = match.group(2)
            val meters: Double = DirectNavigationMessage.distanceInMeters(number, unit)
            if (!java.lang.Double.isFinite(meters)) return null

            return DirectNavigationMessage(
                Kind.CAMERA,
                "",
                meters,
                match.group(1) + " " + unit,
                0,
                true,
            )
        }

        private fun decimalValue(raw: Any?): BigDecimal? = when (raw) {
            is Number -> raw.toString().toBigDecimalOrNull()
            is String -> raw.trim().toBigDecimalOrNull()
            else -> null
        }

        private fun integerInRange(raw: Any?, min: Int, max: Int): Int? {
            val decimal = decimalValue(raw) ?: return null
            val value = try {
                decimal.intValueExact()
            } catch (ignored: ArithmeticException) {
                return null
            }
            return value.takeIf { it in min..max }
        }

        internal fun distanceInMeters(raw: Any?, metric: Any?): Double {
            val metersPerUnit = when (metric) {
                "m", "м" -> 1
                "km", "км" -> 1000
                else -> return Double.NaN
            }
            val distance = decimalValue(raw) ?: return Double.NaN
            val limit = BigDecimal.valueOf(MAX_DISTANCE_METERS / metersPerUnit)
            if (distance.signum() < 0 || distance > limit) return Double.NaN
            return distance.toDouble() * metersPerUnit
        }

        internal fun roadText(raw: Any?): String {
            if (raw !is String) return ""
            val cleaned = DirectNavigationMessage.ROAD_CONTROLS!!.matcher(raw).replaceAll(" ").trim()
            if (cleaned.equals("null")) return ""
            if (
                cleaned.codePointCount(0, cleaned.length) <=
                    DirectNavigationMessage.MAX_ROAD_CODE_POINTS
            )
                return cleaned
            return cleaned
                .substring(
                    0,
                    cleaned.offsetByCodePoints(0, DirectNavigationMessage.MAX_ROAD_CODE_POINTS),
                )
                .trim()
        }

        // Bound recursion in the platform JSON parser before it processes unknown fields.
        private fun hasBoundedNesting(input: String): Boolean {
            var depth: Int = 0
            var inString: Boolean = false
            var i: Int = 0
            while (i < input.length) {
                val character: Char = input.get(i)
                if (inString && character == '\\') {
                    i++
                } else if (character == '"') {
                    inString = !inString
                } else if (!inString && (character == '[' || character == '{')) {
                    if (++depth > DirectNavigationMessage.MAX_JSON_DEPTH) return false
                } else if (!inString && (character == ']' || character == '}')) {
                    if (--depth < 0) return false
                }
                i++
            }
            return !inString && depth == 0
        }
    }
}
