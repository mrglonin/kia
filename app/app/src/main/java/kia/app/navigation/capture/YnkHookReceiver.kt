package kia.app.navigation.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BadParcelableException
import android.os.SystemClock
import kia.app.core.AppLog
import kia.app.core.settings.AppSettings
import kia.app.navigation.domain.NavigationModeSettings

/**
 * Приёмник событий YNK (Yandex Navigator Kia): действие [ACTION], JSON-строка в extra "payload".
 * При выбранном профиле приёмник запоминает сообщения в [YnkHookState].
 * События для приборки передаёт в [DirectNavIngress] с декодером YNK.
 */
class YnkHookReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null || intent.action != ACTION) return
        if (!AppSettings.ynkProfile(context)) return
        val payload = try { intent.getStringExtra(EXTRA_PAYLOAD) }
            catch (_: BadParcelableException) { return } catch (_: ClassCastException) { return }
        val packet = YnkDecoder.packet(payload) ?: return
        val event = packet.name
        val now = SystemClock.elapsedRealtime()
        YnkHookState.put(event, packet.json, now)
        count++
        if (now - lastLogAt >= LOG_EVERY_MS) {
            lastLogAt = now
            AppLog.navigation(context, "YNK hook: принято $count событий, последнее $event")
        }
        // RouteState точнее RouteActive: знает про загрузку, перестроение и финиш. Старым версиям YNK хватает RouteActive.
        if (event in ROUTE_DATA) {
            val state = YnkHookState.get("RouteState")?.optString("value")
            if (!acceptsRouteData(event, state, YnkHookState.ageBase("RouteState"), now)) return
        }
        // Диагностика по-прежнему видит Ahead во всех режимах. Разбор пары нужен лишь в TBT.
        if (event == "Ahead" && !NavigationModeSettings.isTbt(context)) return
        if (event in FORWARD) {
            try { DirectNavIngress.acceptYnk(context.applicationContext, packet) }
            catch (e: Exception) { AppLog.navigation(context, "YNK hook: пересылка $event: ${e.javaClass.simpleName}") }
        }
    }

    companion object {
        const val ACTION = "kia.ynk.NAVI_HOOK"
        const val EXTRA_PAYLOAD = "payload"
        private const val LOG_EVERY_MS = 10000L
        private var lastLogAt = 0L
        private var count = 0L
        /** События YNK, которые приборка уже умеет разбирать. */
        internal val FORWARD = setOf(
            "RouteActive", "Maneuver", "Maneuver.ExitNumber", "Eta.DistanceLeft", "Eta.TimeLeft",
            "Eta.ArrivalTime", "SpeedLimit", "SpeedLimit.Alarm", "Camera",
            "RouteState", "Route.Points", "Route.GeometryAhead", "Lanes", "Ahead", "Destination", "Position", "RoadName",
            "TrafficLights", "Alert", "TrafficLevel",
        )

        private val ROUTE_DATA = setOf(
            "Maneuver", "Maneuver.ExitNumber", "Eta.DistanceLeft", "Eta.TimeLeft", "Eta.ArrivalTime",
            "RouteActive", "Route.Points", "Route.GeometryAhead", "Lanes", "Ahead", "Destination",
        )

        internal fun acceptsRouteData(event: String, state: String?, receivedAt: Long, now: Long): Boolean {
            val geometry = event == "Route.Points" || event == "Route.GeometryAhead"
            if (!YnkRouteState.takesPriority(state, receivedAt, now)) return !geometry
            // При перестроении манёвр и ETA ещё могут быть старыми. YNK повторит их на ACTIVE,
            // а геометрию нового маршрута может передать единственный раз во время REROUTING.
            return when (YnkRouteState.of(state)) {
                YnkRouteState.ACTIVE -> event != "RouteActive"
                YnkRouteState.REROUTING -> geometry
                else -> false
            }
        }
    }
}
