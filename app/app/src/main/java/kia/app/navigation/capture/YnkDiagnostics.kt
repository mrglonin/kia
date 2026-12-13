package kia.app.navigation.capture

import android.content.Context
import android.os.SystemClock
import org.json.JSONObject

/** События YNK и состояние подключения. Стрелка показывает поддержку события, без подтверждения доставки. */
internal object YnkDiagnostics {
    private val ORDER = listOf(
        "RouteState", "RouteActive", "RouteStatus", "RoadName", "Maneuver", "Maneuver.ExitNumber", "Lanes", "DirectionSigns", "Ahead",
        "Eta.DistanceLeft", "Eta.TimeLeft", "Eta.ArrivalTime", "RouteProgress",
        "SpeedLimit", "SpeedLimit.Alarm", "Speed", "Camera", "TrafficLights", "Alert",
        "Destination", "Position", "Route.Points", "Route.GeometryAhead", "TrafficLevel", "Heartbeat",
    )

    fun text(context: Context): String {
        val now = SystemClock.elapsedRealtime()
        val snap = YnkHookState.snapshot()
        val sb = StringBuilder()
        val newest = snap.keys.maxOfOrNull { YnkHookState.ageBase(it) } ?: -1L
        val total = snap.keys.sumOf { YnkHookState.count(it) }
        sb.append("YNK · приём: ")
        if (newest < 0) sb.append("событий нет — навигатор не шлёт или kia.app не запускали после установки")
        else sb.append("$total событий, последнее ${(now - newest) / 1000} с назад")
        sb.append('\n').append(DirectNavIngress.diagnostics(context))
        sb.append("\n— что пришло от навигатора (→ поддерживается вывод на приборку) —")
        val keys = ORDER.filter { it in snap } + snap.keys.filter { it !in ORDER }.sorted()
        for (k in keys) {
            val json = snap[k] ?: continue
            val age = (now - YnkHookState.ageBase(k)) / 1000
            val mark = if (k in YnkHookReceiver.FORWARD) "→" else "·"
            sb.append("\n$mark $k ×${YnkHookState.count(k)} (${age} с): ").append(brief(json))
        }
        return sb.toString()
    }

    internal fun brief(json: JSONObject): String {
        if (json.optString("event") == "Route.Points" || json.optString("event") == "Route.GeometryAhead") return "точек ${json.optJSONArray("points")?.length() ?: 0}"
        val parts = ArrayList<String>()
        val it = json.keys()
        while (it.hasNext()) {
            val key = it.next()
            if (key == "event") continue
            val v = json.opt(key)
            if (v == null || v == JSONObject.NULL) continue
            parts.add("$key=" + v.toString())
        }
        val out = parts.joinToString(" ")
        return if (out.length > 110) out.substring(0, 110) + "…" else out.ifEmpty { "—" }
    }
}
