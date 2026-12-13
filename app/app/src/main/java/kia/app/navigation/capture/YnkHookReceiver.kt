package kia.app.navigation.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BadParcelableException
import android.os.SystemClock
import kia.app.core.AppLog
import kia.app.core.settings.AppSettings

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
        if (event == "RouteActive" || event in ROUTE_DATA) {
            val state = YnkHookState.get("RouteState")?.optString("value")
            if (YnkRouteState.takesPriority(state, YnkHookState.ageBase("RouteState"), now)) {
                // A late turn can otherwise restart a stopped route, and late ETA can leak into the next one.
                // During rerouting MapKit can still report the old turn. YNK replays guidance on ACTIVE.
                if (event == "RouteActive" || YnkRouteState.of(state) in NO_GUIDANCE) return
            }
        }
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
            "RouteState", "Lanes", "Destination", "Position", "RoadName",
            "TrafficLights", "Alert", "TrafficLevel",
        )

        private val NO_GUIDANCE = setOf(YnkRouteState.OFF, YnkRouteState.ERROR, YnkRouteState.FINISHED,
            YnkRouteState.LOADING, YnkRouteState.READY, YnkRouteState.REROUTING)
        private val ROUTE_DATA = setOf(
            "Maneuver", "Maneuver.ExitNumber", "Eta.DistanceLeft", "Eta.TimeLeft", "Eta.ArrivalTime",
            "Lanes", "Destination",
        )
    }
}
