package kia.app.navigation.capture

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Состояние маршрута YNK. Формат — событие RouteState в INTEGRATION.md проекта YNK. */
internal enum class YnkRouteState { OFF, LOADING, READY, ACTIVE, REROUTING, FINISHED, ERROR;
    companion object {
        fun of(value: String?): YnkRouteState? = entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
    }
}

/**
 * Ближайший знак полос, по которому понятно, куда ехать.
 * [atManeuver] — знак стоит у самого манёвра: там показываем манёвр, а не полосы.
 */
internal data class YnkLaneSign(val maneuver: String, val grayRoad: String, val meters: Int, val atManeuver: Boolean)

/** Ближайший светофор. [color] пуст, если Яндекс не знает сигнал; [seconds] — сколько он ещё горит. */
internal data class YnkLight(val meters: Int, val color: String, val seconds: Int?)

/** Дорожное событие впереди с коротким названием для приборки. */
internal data class YnkRoadEvent(val label: String, val meters: Int)

/** То, чего нет в формате mVite: состояние маршрута, точка финиша, положение машины, текущая улица. */
internal data class YnkUpdate(
    val routeState: YnkRouteState? = null,
    val finishLat: Double = Double.NaN,
    val finishLon: Double = Double.NaN,
    val finishName: String? = null,
    val lat: Double = Double.NaN,
    val lon: Double = Double.NaN,
    val heading: Float = Float.NaN,
    val accuracy: Float = Float.NaN,
    val speedKmh: Int = 0,
    val road: String? = null,
    /** true — пришло событие Lanes; [laneSign] == null тогда значит «подсказки больше нет». */
    val replaceLaneSign: Boolean = false,
    val laneSign: YnkLaneSign? = null,
    /** true — пришло событие TrafficLights; [light] == null тогда значит «впереди светофора нет». */
    val replaceLight: Boolean = false,
    val light: YnkLight? = null,
    /** null — событие Alert не приходило. */
    val events: List<YnkRoadEvent>? = null,
    /** true — пришло событие TrafficLevel; [jam] == null тогда значит «балл неизвестен». */
    val replaceJam: Boolean = false,
    val jam: Int? = null,
) {
    val hasFinish get() = !finishLat.isNaN() && !finishLon.isNaN()
    val hasPosition get() = !lat.isNaN() && !lon.isNaN()
}

/** Переводит события YNK в общий вид. Остальные события разбирает [MviteDecoder]: их формат совпадает. */
internal object YnkDecoder {
    /** Знак полос относится к манёвру, если стоит не дальше этого расстояния до него. */
    private const val LANE_TO_MANEUVER_METERS = 200
    private val LEFT = setOf("left", "left_sharp", "left_slight")
    private val RIGHT = setOf("right", "right_sharp", "right_slight")
    private val LANE_MANEUVERS = mapOf(
        "straight" to "context_ra_forward",
        "left" to "context_ra_turn_left", "right" to "context_ra_turn_right",
        "left_slight" to "context_ra_take_left", "right_slight" to "context_ra_take_right",
        "left_sharp" to "context_ra_hard_turn_left", "right_sharp" to "context_ra_hard_turn_right",
        "uturn_left" to "context_ra_turn_back_left", "uturn_right" to "context_ra_turn_back_right",
    )
    private val OWN = setOf("RouteState", "Lanes", "Destination", "Position", "RoadName",
        "TrafficLights", "Alert", "TrafficLevel")
    private val COLORS = mapOf("RED" to "красный", "RED_AND_YELLOW" to "жёлтый", "YELLOW" to "жёлтый", "GREEN" to "зелёный")
    /** Порядок важен: у камер среди меток есть и POLICE. Чаты и прочее на приборку не выводим. */
    private val EVENT_LABELS = listOf(
        "ACCIDENT" to "ДТП", "CLOSED" to "Перекрыто", "RECONSTRUCTION" to "Ремонт дороги", "DRAWBRIDGE" to "Разводной мост",
        "SPEED_CONTROL" to "Камера", "LANE_CONTROL" to "Камера", "CROSS_ROAD_CONTROL" to "Камера",
        "ROAD_MARKING_CONTROL" to "Камера", "NO_STOPPING_CONTROL" to "Камера", "MOBILE_CONTROL" to "Камера",
        "TRAFFIC_CONTROL" to "Камера", "POLICE_PATROL" to "ДПС", "POLICE" to "ДПС", "SCHOOL" to "Школа",
        "PEDESTRIAN_DANGER" to "Пешеходы", "OVERTAKING_DANGER" to "Опасный обгон",
        "CROSS_ROAD_DANGER" to "Опасный перекрёсток", "DANGER" to "Опасно", "TRAFFIC_ALERT" to "Внимание",
    )

    fun read(payload: String): DirectNavigationUpdate? {
        val json = try { JSONObject(payload) } catch (_: JSONException) { return null }
        val event = json.optString("event")
        if (event !in OWN) return MviteNavigationMessage.parse(payload)?.let { MviteDecoder.describe(it) }
        return when (event) {
            "RouteState" -> {
                val state = YnkRouteState.of(json.optString("value")) ?: return null
                DirectNavigationUpdate("Состояние маршрута", json.optString("text").ifBlank { state.name },
                    ynk = YnkUpdate(routeState = state))
            }
            "Lanes" -> lanes(json.optJSONArray("items"))
            "TrafficLights" -> {
                val light = light(json.optJSONArray("items"))
                DirectNavigationUpdate("Светофор", light?.let { "${it.meters} м ${it.color}".trim() } ?: "нет",
                    ynk = YnkUpdate(replaceLight = true, light = light))
            }
            "Alert" -> {
                val events = events(json.optJSONArray("items"))
                DirectNavigationUpdate("События", events.firstOrNull()?.let { "${it.label} ${it.meters} м" } ?: "нет",
                    ynk = YnkUpdate(events = events))
            }
            "TrafficLevel" -> {
                val level = if (json.isNull("value")) null else json.optInt("value", -1).takeIf { it in 0..10 }
                DirectNavigationUpdate("Пробки", level?.toString() ?: "неизвестно",
                    ynk = YnkUpdate(replaceJam = true, jam = level))
            }
            "Destination" -> {
                val lat = json.optDouble("lat"); val lon = json.optDouble("lon")
                if (lat.isNaN() || lon.isNaN()) return null
                val name = text(json, "address") ?: text(json, "title")
                DirectNavigationUpdate("Финиш", name ?: "точка получена",
                    ynk = YnkUpdate(finishLat = lat, finishLon = lon, finishName = name))
            }
            "Position" -> {
                val lat = json.optDouble("lat"); val lon = json.optDouble("lon")
                if (lat.isNaN() || lon.isNaN()) return null
                val speed = json.optInt("speed", 0)
                DirectNavigationUpdate("Положение", "$speed км/ч", ynk = YnkUpdate(
                    lat = lat, lon = lon, speedKmh = speed,
                    heading = json.optDouble("heading").toFloat(), accuracy = json.optDouble("accuracy").toFloat()))
            }
            else -> {
                val road = text(json, "value").orEmpty()
                DirectNavigationUpdate("Улица", road.ifEmpty { "нет" }, ynk = YnkUpdate(road = road))
            }
        }
    }

    private fun text(json: JSONObject, key: String): String? =
        MviteNavigationMessage.roadText(json.opt(key)).ifEmpty { null }

    /**
     * Серая дорога перекрёстка — все направления со знака полос, как в моде 7.10.
     * Берём только знак ближайшего манёвра, иначе на приборке окажется чужой перекрёсток.
     */
    internal fun lanes(items: JSONArray?): DirectNavigationUpdate =
        laneRoad(items).copy(ynk = YnkUpdate(replaceLaneSign = true, laneSign = laneSign(items)))

    /** Ближайший впереди знак. Если на нём рекомендовано несколько направлений, выбирать за водителя нельзя. */
    internal fun laneSign(items: JSONArray?): YnkLaneSign? {
        val item = (0 until (items?.length() ?: 0)).mapNotNull { items!!.optJSONObject(it) }
            .filter { it.optInt("dist", 0) > 0 }.minByOrNull { it.optInt("dist") } ?: return null
        val maneuver = strings(item.optJSONArray("recommended")).singleOrNull()?.let { LANE_MANEUVERS[it] } ?: return null
        val allowed = strings(item.optJSONArray("allowed"))
        val toManeuver = if (item.isNull("distToManeuver")) -1 else item.optInt("distToManeuver", -1)
        return YnkLaneSign(maneuver, grayRoad(allowed), item.optInt("dist"), toManeuver in 0..LANE_TO_MANEUVER_METERS)
    }

    /** У одного светофора бывает несколько секций: основная важнее дополнительной. */
    internal fun light(items: JSONArray?): YnkLight? {
        val item = objects(items).filter { it.optInt("dist", -1) >= 0 }
            .minWithOrNull(compareBy({ it.optInt("dist") }, { it.optString("section") == "ADDITIONAL" })) ?: return null
        val seconds = if (item.isNull("time")) null else item.optInt("time", 0).takeIf { it in 1..999 }
        return YnkLight(item.optInt("dist"), COLORS[item.optString("signal")].orEmpty(), seconds)
    }

    internal fun events(items: JSONArray?): List<YnkRoadEvent> = objects(items).mapNotNull { item ->
        val tags = strings(item.optJSONArray("tags"))
        val label = EVENT_LABELS.firstOrNull { it.first in tags }?.second
        val meters = item.optInt("dist", -1)
        if (label == null || meters < 0) null else YnkRoadEvent(label, meters)
    }.sortedBy { it.meters }

    private fun objects(items: JSONArray?): List<JSONObject> =
        (0 until (items?.length() ?: 0)).mapNotNull { items!!.optJSONObject(it) }

    private fun grayRoad(allowed: Set<String>): String {
        val parts = listOf(
            "straight" to ("straight" in allowed),
            "left" to allowed.any { it in LEFT },
            "right" to allowed.any { it in RIGHT },
        ).filter { it.second }.joinToString("_") { it.first }
        return if (parts.isEmpty()) "" else "context_ra_gray_$parts"
    }

    private fun laneRoad(items: JSONArray?): DirectNavigationUpdate {
        for (i in 0 until (items?.length() ?: 0)) {
            val item = items!!.optJSONObject(i) ?: continue
            if (item.isNull("distToManeuver")) continue
            val toManeuver = item.optInt("distToManeuver", -1)
            if (toManeuver !in 0..LANE_TO_MANEUVER_METERS) continue
            val allowed = strings(item.optJSONArray("allowed"))
            val road = DirectRoadHint(
                straight = "straight" in allowed,
                left = allowed.any { it in LEFT },
                right = allowed.any { it in RIGHT },
                // Расстояние до самого манёвра: по нему полосы сопоставляются с поворотом.
                meters = (item.optInt("dist", 0) + toManeuver).coerceAtLeast(1),
            )
            if (!road.straight && !road.left && !road.right) continue
            return DirectNavigationUpdate("Полосы", item.optString("text").ifBlank { "есть" }, road = road, replaceRoad = true)
        }
        return DirectNavigationUpdate("Полосы", "", road = null, replaceRoad = true, diagnosticDescription = "нет")
    }

    private fun strings(array: JSONArray?): Set<String> =
        (0 until (array?.length() ?: 0)).mapTo(LinkedHashSet()) { array!!.optString(it) }
}
