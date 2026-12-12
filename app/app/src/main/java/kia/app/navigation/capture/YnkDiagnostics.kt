package kia.app.navigation.capture

import android.content.Context
import android.os.SystemClock
import kia.app.core.settings.AppSettings
import kia.app.protocol.adapter.AdapterGateway
import org.json.JSONObject

/** Подробная отладка профиля YNK: что пришло от навигатора и что ушло в приборку. */
internal object YnkDiagnostics {
    private val ORDER = listOf(
        "RouteState", "RouteActive", "RouteStatus", "RoadName", "Maneuver", "Maneuver.ExitNumber", "Lanes", "DirectionSigns", "Ahead",
        "Eta.DistanceLeft", "Eta.TimeLeft", "Eta.ArrivalTime", "RouteProgress",
        "SpeedLimit", "SpeedLimit.Alarm", "Speed", "Camera", "TrafficLights", "Alert",
        "Destination", "Position", "TrafficLevel", "Heartbeat",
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
        val gateway = try { AdapterGateway.get(context) } catch (_: Exception) { null }
        val adapter = if (gateway?.usbReady() == true) "адаптер подключён" else "адаптер не подключён"
        val session = gateway?.mviteRouteSession() != null
        sb.append("\nПриборка: $adapter · ")
        sb.append(if (session) "пересылка идёт" else "пересылка ждёт адаптер (события только копятся)")
        val body = DirectMviteIngress.diagnostics(context).replace("mVite", "YNK")
        sb.append('\n').append(body)
        sb.append("\n— что пришло от навигатора (→ ушло в приборку) —")
        val keys = ORDER.filter { it in snap } + snap.keys.filter { it !in ORDER }.sorted()
        for (k in keys) {
            val json = snap[k] ?: continue
            val age = (now - YnkHookState.ageBase(k)) / 1000
            val mark = if (k in YnkHookReceiver.FORWARD) "→" else "·"
            sb.append("\n$mark $k ×${YnkHookState.count(k)} (${age} с): ").append(brief(json))
        }
        return sb.toString()
    }

    private fun brief(json: JSONObject): String {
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
