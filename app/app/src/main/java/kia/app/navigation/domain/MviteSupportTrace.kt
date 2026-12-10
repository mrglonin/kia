package kia.app.navigation.domain

import android.os.SystemClock
import kia.app.core.model.NavigationState
import kia.app.diagnostics.SupportEvents
import kia.app.navigation.capture.MviteNavigationMessage.Kind
import kia.app.protocol.adapter.MviteRouteSession

/** A small in-process summary so busy adapter TX logs cannot erase the last route startup. */
internal object MviteSupportTrace : MviteStartupTrace(
    { SystemClock.elapsedRealtime() }, { SupportEvents.detail("nav", it) }
)

internal open class MviteStartupTrace(private val now: () -> Long, private val emit: (String) -> Unit) {
    private var owner: MviteRouteSession? = null
    private var ended = false
    private var lastMode: Pair<String, Long>? = null
    // Only internal fixed tokens are used as keys. No event values, raw source or route text.
    private val marks = linkedMapOf<String, Long>()

    @Synchronized fun received(session: MviteRouteSession, kind: Kind, on: Boolean, active: Boolean) {
        val token = when (kind) {
            Kind.ROUTE_ACTIVE -> if (on) "route_on" else "route_off"
            Kind.MANEUVER -> "maneuver"
            Kind.ROUTE_DISTANCE -> "distance"
            Kind.REMAINING_TIME -> "remaining_time"
            Kind.ARRIVAL_TIME -> "arrival_time"
            else -> return
        }
        if (session !== owner || (ended && token != "route_off")) {
            marks.clear()
            owner = session
            ended = false
        }
        val phase = if (active) "active" else "inactive"
        // A pre-activation metric may get refreshed while Kia waits. Preserve the latest such
        // receipt and the first receipt after activation, without emitting at navigator poll rate.
        mark("rx=$token phase=$phase", refresh = !active && token in metrics)
        if (token == "route_off" && !active) ended = true
    }

    enum class RoadUpdate { RECEIVED, CLEARED, MATCHED, WRITTEN }
    // Only stages are recorded, never the directions, street name or position.
    private var lastSpeedLimit: Pair<Boolean, Long>? = null
    @Synchronized fun speedLimit(positive: Boolean) { lastSpeedLimit = positive to now() }

    @Synchronized fun speedLimitSnapshot(): String {
        val (positive, time) = lastSpeedLimit ?: return "nav mvite last_speed_limit=none_in_process"
        return "nav mvite last_speed_limit=${if (positive) "positive" else "clear"} age_ms=${(now() - time).coerceAtLeast(0L)}"
    }

    @Synchronized fun road(update: RoadUpdate) { mark("lanes=" + update.name.lowercase(java.util.Locale.ROOT)) }

    @Synchronized fun skipped(session: MviteRouteSession, otherSource: Boolean) {
        if (owner === session) mark(if (otherSource) "skip=other_active_source" else "skip=source_policy")
    }

    @Synchronized fun replay(kind: Kind?) {
        val token = when (kind) {
            Kind.ROUTE_DISTANCE -> "distance"
            Kind.REMAINING_TIME -> "remaining_time"
            Kind.ARRIVAL_TIME -> "arrival_time"
            else -> return
        }
        mark("replay=$token")
    }

    @Synchronized fun routeOn(maneuver: Boolean) {
        mode(if (maneuver) "mode=NAV reason=maneuver" else "mode=NAV reason=route_on")
    }

    @Synchronized fun reconnected() { mode("mode=NAV reason=usb_reconnected") }

    @Synchronized fun routeOff(source: String?) {
        val reason = when (source) {
            NavigationState.MVITE_SOURCE -> "route_off"
            "route_loading_no_metrics" -> "no_metrics_timeout"
            "navigation_disabled" -> "disabled"
            "mvite_session_changed" -> "session_changed"
            "finish_hold" -> "finish_hold_ended"
            "yandex_watchdog_stale" -> "watchdog_stale"
            "restored_route_unconfirmed" -> "restore_unconfirmed"
            else -> when {
                source?.startsWith("auto_source_handoff_") == true -> "source_handoff"
                source?.startsWith("source_mode_") == true -> "source_changed"
                else -> "other"
            }
        }
        mode("mode=COMPASS reason=$reason")
        ended = true
    }

    // Returned lines describe the most recently observed cycle in this process, not necessarily
    // a live route. LinkedHashMap iteration preserves arrival order even within one millisecond.
    @Synchronized fun snapshot(): List<String> {
        if (marks.isEmpty()) return listOf("nav mvite last_cycle=none_in_process")
        val at = now()
        val status = if (ended) "ended" else "observed"
        return buildList {
            add("nav mvite last_cycle=$status")
            // Inactive metrics can arrive after a timeout and start the next observed cycle.
            // Keep the preceding mode decision when it is not already in this cycle's marks.
            lastMode?.let { (key, time) ->
                if (key !in marks) add("nav mvite previous_cycle $key age_ms=${(at - time).coerceAtLeast(0L)}")
            }
            for ((key, time) in marks) add("nav mvite last_cycle $key age_ms=${(at - time).coerceAtLeast(0L)}")
        }
    }

    private fun mode(key: String) {
        mark(key)
        lastMode = key to marks.getValue(key)
    }

    private fun mark(key: String, refresh: Boolean = false) {
        if (!marks.containsKey(key)) {
            marks[key] = now()
            emit("nav mvite $key")
        } else if (refresh) {
            marks.remove(key)
            marks[key] = now()
        }
    }

    private companion object { val metrics = setOf("distance", "remaining_time", "arrival_time") }
}
