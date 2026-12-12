package kia.app.navigation.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import kia.app.core.AppLog
import kia.app.core.settings.AppSettings
import org.json.JSONObject

/**
 * Приёмник событий YNK (Yandex Navigator Kia): действие [ACTION], JSON-строка в extra "payload".
 * При выбранном профиле приёмник запоминает сообщения в [YnkHookState].
 * События для приборки передаёт в [DirectNavIngress] с декодером YNK.
 */
class YnkHookReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null || intent.action != ACTION) return
        if (!AppSettings.ynkProfile(context)) return
        val payload = intent.getStringExtra(EXTRA_PAYLOAD)
        if (payload.isNullOrEmpty() || payload.length > MAX_PAYLOAD) return
        val json = try { JSONObject(payload) } catch (_: Exception) { return }
        val event = json.optString("event", "")
        if (event.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        YnkHookState.put(event, json, now)
        count++
        if (now - lastLogAt >= LOG_EVERY_MS) {
            lastLogAt = now
            AppLog.navigation(context, "YNK hook: принято $count событий, последнее $event")
        }
        // RouteState точнее RouteActive: знает про загрузку, перестроение и финиш. Старым версиям YNK хватает RouteActive.
        if (event == "RouteActive" && routeStateFresh(now)) return
        if (event in FORWARD) {
            try { DirectNavIngress.accept(context.applicationContext, DirectNavProfile.YNK) { payload } }
            catch (e: Exception) { AppLog.navigation(context, "YNK hook: пересылка $event: ${e.javaClass.simpleName}") }
        }
    }

    companion object {
        const val ACTION = "kia.ynk.NAVI_HOOK"
        const val EXTRA_PAYLOAD = "payload"
        /** Несколько знаков полос подряд не помещаются в 4 КБ. */
        private const val MAX_PAYLOAD = 32_768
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

        /** YNK повторяет полное состояние раз в 15 с. */
        private const val ROUTE_STATE_FRESH_MS = 45_000L
        private fun routeStateFresh(now: Long): Boolean {
            val at = YnkHookState.ageBase("RouteState")
            return at >= 0 && now - at <= ROUTE_STATE_FRESH_MS
        }
    }
}
