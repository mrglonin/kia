package kia.app.navigation.capture

import kia.app.navigation.domain.OfflinePoint
import kia.app.navigation.domain.YnkTbtCue
import kia.app.navigation.domain.YnkTbtGuide
import org.json.JSONArray
import org.json.JSONObject

/** Состояние маршрута YNK. Формат — событие RouteState в INTEGRATION.md проекта YNK. */
internal enum class YnkRouteState { OFF, LOADING, READY, ACTIVE, REROUTING, FINISHED, ERROR;
    companion object {
        fun of(value: String?): YnkRouteState? = entries.firstOrNull { it.name.equals(value, ignoreCase = true) }

        /** YNK повторяет состояние каждые 15 с. Неизвестный статус не должен блокировать RouteActive. */
        fun takesPriority(value: String?, receivedAt: Long, now: Long): Boolean =
            receivedAt >= 0L && now - receivedAt in 0L..45_000L && of(value) != null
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

/** Дополнительные события YNK, включая точку финиша, положение машины и текущую улицу. */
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
    /** null — другое событие. Пустой список сбрасывает прежнюю геометрию целиком. */
    val routePoints: List<OfflinePoint>? = null,
    /** Positive for a detailed moving window from YNK 1.2.16, zero for a full Route.Points. */
    val geometryGeneration: Long = 0,
    /** Только явный пустой массив Lanes.items подтверждает отсутствие знаков. */
    val hasLaneItems: Boolean = false,
    /** Все знаки относятся к проезду прямо до основного поворота. */
    val onlyEarlierLanes: Boolean = false,
    /** Физические полосы из Lanes и пара манёвров из Ahead обновляются независимо. */
    val laneCue: YnkTbtCue? = null,
    val replaceAhead: Boolean = false,
    val aheadCue: YnkTbtCue? = null,
) {
    val hasFinish get() = !finishLat.isNaN() && !finishLon.isNaN()
    val hasPosition get() = !lat.isNaN() && !lon.isNaN()
}

/** Декодирует расширенные события YNK, базовые обрабатывает [DirectNavDecoder]. */
internal object YnkDecoder : DirectPacketDecoder {
    /** Несколько знаков полос подряд не помещаются в 4 КБ. */
    private const val MAX_PAYLOAD = 32_768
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

    fun packet(payload: String?): DirectNavPacket? = DirectNavPacket.parse(payload, MAX_PAYLOAD)

    override fun read(payload: String): DirectNavigationUpdate? = packet(payload)?.let(::read)

    override fun read(packet: DirectNavPacket): DirectNavigationUpdate? {
        if (packet.raw.length > MAX_PAYLOAD) return null
        val json = packet.json
        return when (packet.name) {
            "Eta.TimeLeft" -> if (DirectNavigationMessage.supports(packet)) remainingTime(json) else null
            "Maneuver" -> {
                val base = DirectNavigationMessage.fromPacket(packet) ?: return null
                val icon = YnkTbtIcon.read(base.maneuver, base.text, json)
                DirectNavDecoder.describe(if (icon == null) base else base.copy(tbtIcon = icon))
            }
            "Maneuver.ExitNumber" -> {
                // ModHook присылает явное null при выходе с кольца или завершении маршрута.
                if (json.has("value") && json.isNull("value") && DirectNavigationMessage.supports(packet)) {
                    DirectNavDecoder.describe(DirectNavigationMessage(
                        DirectNavigationMessage.Kind.EXIT_NUMBER, "", 0.0, "", 0, false))
                } else DirectNavDecoder.read(packet)
            }
            "RouteState" -> {
                val state = YnkRouteState.of(json.optString("value")) ?: return null
                DirectNavigationUpdate("Состояние маршрута", json.optString("text").ifBlank { state.name },
                    ynk = YnkUpdate(routeState = state))
            }
            "Route.GeometryAhead" -> {
                val generation = (json.opt("generation") as? Number)?.toLong() ?: return null
                val from = json.optLong("from", -1)
                val to = json.optLong("to", -1)
                if (generation <= 0 || from < 0 || to <= from) return null
                val points = routePoints(json)
                if (points.isEmpty()) return null
                DirectNavigationUpdate("Ближайший участок", "точек ${points.size}",
                    ynk = YnkUpdate(routePoints = points, geometryGeneration = generation))
            }
            "Route.Points" -> {
                val points = routePoints(json)
                DirectNavigationUpdate("Геометрия маршрута", "точек ${points.size}",
                    ynk = YnkUpdate(routePoints = points))
            }
            "Lanes" -> lanes(json.optJSONArray("items"))
            "Ahead" -> {
                val cue = followingTurn(json.optJSONArray("items"))
                DirectNavigationUpdate("Следующий манёвр", cue?.text ?: "нет",
                    ynk = YnkUpdate(replaceAhead = true, aheadCue = cue))
            }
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
            "RoadName" -> {
                val road = text(json, "value").orEmpty()
                DirectNavigationUpdate("Улица", road.ifEmpty { "нет" }, ynk = YnkUpdate(road = road))
            }
            else -> DirectNavDecoder.read(packet)
        }
    }

    /** ModHook.emitRouteExtras прореживает маршрут с целым шагом. В нём может быть больше 150 точек. */
    private fun routePoints(json: JSONObject): List<OfflinePoint> {
        val points = json.optJSONArray("points") ?: return emptyList()
        val size = points.length()
        if (size !in 2..320 || (json.opt("count") as? Number)?.toDouble() != size.toDouble()) return emptyList()
        val result = ArrayList<OfflinePoint>(size)
        for (i in 0 until size) {
            // Пропуск повреждённой точки соединил бы две несмежные части дороги.
            val point = points.optJSONObject(i) ?: return emptyList()
            val lat = (point.opt("lat") as? Number)?.toDouble() ?: return emptyList()
            val lon = (point.opt("lon") as? Number)?.toDouble() ?: return emptyList()
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return emptyList()
            result.add(OfflinePoint(lat, lon))
        }
        return result
    }

    /** ModHook.emitEta заменяет нулевые компоненты на null. В 1.2.14 округление могло дать 60 минут. */
    private fun remainingTime(json: JSONObject): DirectNavigationUpdate? {
        if (json.isNull("day") && json.isNull("hour") && json.isNull("minute")) return null
        fun part(key: String, max: Int): Int? = if (json.isNull(key)) 0
            else DirectNavigationMessage.integerInRange(json.opt(key), 0, max)
        val days = part("day", 41) ?: return null
        val hours = part("hour", if (days == 0) 999 else 23) ?: return null
        val minutes = part("minute", 60) ?: return null
        val total = (days * 24 + hours) * 60 + minutes
        if (total >= 1000 * 60) return null
        return DirectNavDecoder.describe(DirectNavigationMessage.timeMessage(
            DirectNavigationMessage.Kind.REMAINING_TIME, total))
    }

    private fun text(json: JSONObject, key: String): String? =
        DirectNavigationMessage.roadText(json.opt(key)).ifEmpty { null }

    /** Для основной схемы важна близость к повороту, для промежуточной стрелки — к машине. */
    internal fun lanes(items: JSONArray?): DirectNavigationUpdate {
        var main: JSONObject? = null
        var nearest: JSONObject? = null
        var onlyEarlier = items != null && items.length() > 0
        for (i in 0 until (items?.length() ?: 0)) {
            val item = items!!.optJSONObject(i)
            if (onlyEarlier && (item == null || !isEarlierSign(item))) onlyEarlier = false
            if (item == null) continue
            val meters = item.optInt("dist", -1)
            if (meters < 0) continue
            if (meters > 0 && (nearest == null || meters < nearest.getInt("dist"))) nearest = item
            val gap = item.optInt("distToManeuver", -1)
            if (gap in 0..LANE_TO_MANEUVER_METERS && (main == null || gap < main.getInt("distToManeuver"))) {
                main = item
            }
        }
        val sign = nearest?.let(::laneSign)
        val road = main?.let(::laneRoad)
        val description = if (road == null) "" else main.optString("text").ifBlank { "есть" }
        return DirectNavigationUpdate("Полосы", description, road = road, replaceRoad = true,
            diagnosticDescription = description.ifBlank { "нет" },
            ynk = YnkUpdate(replaceLaneSign = true, laneSign = sign, hasLaneItems = items?.length() != 0,
                onlyEarlierLanes = onlyEarlier, laneCue = nearest?.let(::laneCue)))
    }

    private fun JSONObject.meters(field: String, min: Int, max: Int) =
        DirectNavigationMessage.integerInRange(opt(field) as? Number, min, max)

    // Сравниваем с первой стрелкой. Нельзя пропустить неизвестный второй манёвр и взять третий.
    private fun followingTurn(items: JSONArray?): YnkTbtCue? {
        if (items == null) return null
        var first: JSONObject? = null
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: return null
            when (item.optString("kind")) {
                "light", "camera", "lanes" -> continue
                "maneuver" -> Unit
                else -> return null
            }
            val current = first
            if (current == null) { first = item; continue }
            val meters = current.meters("dist", 1, 1500) ?: return null
            val then = item.meters("dist", meters + 1, 1500) ?: return null
            return YnkTbtGuide.following(current.optString("sign"), meters, item.optString("sign"), then - meters)
        }
        return null
    }

    /** «recommended» перечисляет направления. Номера берём только из реально подсвеченных рядов. */
    private fun laneCue(item: JSONObject): YnkTbtCue? {
        val meters = item.meters("dist", 1, 1000) ?: return null
        val gap = item.meters("distToManeuver", 0, LANE_TO_MANEUVER_METERS) ?: return null
        val lanes = item.optJSONArray("lanes") ?: return null
        if (lanes.length() !in 2..16) return null
        val recommended = strings(item.optJSONArray("recommended"))
        val sign = item.optString("forManeuver")
        val selected = mutableListOf<Int>()
        for (index in 0 until lanes.length()) {
            val layers = lanes.optJSONArray(index) ?: return null
            var special = false
            var highlight = false
            for (j in 0 until layers.length()) {
                val layer = layers.optJSONObject(j) ?: return null
                val type = layer.optString("type")
                if (type.endsWith("_LANE")) special = true
                if (layer.opt("isHighlighted") != true) continue
                val direction = YnkTbtGuide.direction(type) ?: return null
                if (direction !in recommended || !YnkTbtGuide.matches(sign, direction)) return null
                highlight = true
            }
            if (highlight && special) return null
            if (highlight) selected.add(index + 1)
        }
        return YnkTbtGuide.lanes(sign, meters + gap, lanes.length(), selected)
    }

    private fun isEarlierSign(item: JSONObject): Boolean {
        // Уточняем только однозначный проезд прямо. Ближний знак может стоять
        // до самого поворота, поэтому оставляем запас даже при разных стрелках.
        if (DirectNavigationMessage.integerInRange(item.opt("dist") as? Number, 1, 1000) == null) return false
        val gap = DirectNavigationMessage.integerInRange(item.opt("distToManeuver") as? Number, 1, 100_000_000)
            ?: return false
        if (gap <= LANE_TO_MANEUVER_METERS && (gap <= 100 ||
            item.optString("forManeuver") !in setOf("turn_left", "turn_right"))) return false
        val recommended = item.optJSONArray("recommended") ?: return false
        if (recommended.length() != 1 || recommended.opt(0) != "straight") return false
        val allowed = strings(item.optJSONArray("allowed"))
        return "straight" in allowed && allowed.all { it in LANE_MANEUVERS }
    }

    /** Если рекомендовано несколько направлений, выбирать за водителя нельзя. */
    private fun laneSign(item: JSONObject): YnkLaneSign? {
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

    private fun laneRoad(item: JSONObject): DirectRoadHint? {
        // Одно и то же forManeuver приходит и для более ранних знаков. Если на таком
        // знаке нужно ехать прямо, его боковые дороги не относятся к предстоящему повороту.
        val gap = item.getInt("distToManeuver")
        if (gap > 0) {
            val recommended = strings(item.optJSONArray("recommended"))
            if (recommended.isNotEmpty()) {
                when (item.optString("forManeuver")) {
                    "turn_left" -> if (recommended.none { it in LEFT }) return null
                    "turn_right" -> if (recommended.none { it in RIGHT }) return null
                    "forward" -> if ("straight" !in recommended) return null
                }
            }
        }
        val allowed = strings(item.optJSONArray("allowed"))
        return DirectRoadHint(
            straight = "straight" in allowed,
            left = allowed.any { it in LEFT },
            right = allowed.any { it in RIGHT },
            meters = (item.getInt("dist") + gap).coerceAtLeast(1),
        ).takeIf { it.straight || it.left || it.right }
    }

    private fun strings(array: JSONArray?): Set<String> =
        (0 until (array?.length() ?: 0)).mapTo(LinkedHashSet()) { array!!.optString(it) }
}
