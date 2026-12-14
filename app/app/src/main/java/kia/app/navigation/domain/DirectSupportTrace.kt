package kia.app.navigation.domain

import android.os.SystemClock
import kia.app.core.model.NavigationState
import kia.app.diagnostics.SupportEvents
import kia.app.navigation.capture.DirectNavigationMessage.Kind
import kia.app.protocol.adapter.DirectRouteSession

/** A small in-process summary so busy adapter TX logs cannot erase the last route startup. */
internal object DirectSupportTrace : DirectStartupTrace(
    { SystemClock.elapsedRealtime() }, { SupportEvents.detail("nav", it) }
)

internal open class DirectStartupTrace(private val now: () -> Long, private val emit: (String) -> Unit) {
    private var owner: DirectRouteSession? = null
    private var ended = false
    private data class Mark(val profile: String, val key: String, val at: Long)
    private val profile: String get() = owner?.traceTag ?: "direct"
    private var lastMode: Mark? = null
    // Only internal fixed tokens are used as keys. No event values, raw source or route text.
    private val marks = linkedMapOf<String, Long>()

    @Synchronized fun received(session: DirectRouteSession, kind: Kind, on: Boolean, active: Boolean) {
        val token = when (kind) {
            Kind.ROUTE_ACTIVE -> if (on) "route_on" else "route_off"
            Kind.MANEUVER -> "maneuver"
            Kind.ROUTE_DISTANCE -> "distance"
            Kind.REMAINING_TIME -> "remaining_time"
            Kind.ARRIVAL_TIME -> "arrival_time"
            else -> return
        }
        beginCycle(session, reopen = token != "route_off")
        val phase = if (active) "active" else "inactive"
        // A pre-activation metric may get refreshed while Kia waits. Preserve the latest such
        // receipt and the first receipt after activation, without emitting at navigator poll rate.
        mark("rx=$token phase=$phase", refresh = !active && token in metrics)
        if (token == "route_off" && !active) ended = true
    }

    // Preserve the result even when later turns have displaced the first USB writes.
    @Synchronized fun calculation(session: DirectRouteSession, ready: Boolean, written: Boolean) {
        if (!session.ynkProfile) return
        beginCycle(session, reopen = true)
        val phase = if (ready) "ready" else "loading"
        val result = if (written) "written" else "blocked"
        mark("preview=$phase calculation=$result")
    }

    @Synchronized fun rerouting(session: DirectRouteSession, written: Boolean) {
        if (!session.ynkProfile) return
        beginCycle(session)
        mark("rerouting calculation=" + if (written) "written" else "blocked")
    }

    @Synchronized fun rerouteText(session: DirectRouteSession, written: Boolean) {
        if (!session.ynkProfile || session !== owner || ended) return
        mark("rerouting text_repeat=" + if (written) "written" else "blocked")
    }

    @Synchronized fun eta(session: DirectRouteSession, remaining: Boolean, written: Boolean) {
        if (!session.ynkProfile) return
        beginCycle(session)
        val mode = if (remaining) "remaining" else "arrival24"
        mark("eta=$mode tx=" + if (written) "written" else "blocked", refresh = true)
    }

    enum class RoadUpdate { RECEIVED, CLEARED, MATCHED, WRITTEN }
    // Only stages are recorded, never the directions, street name or position.
    private var lastSpeedLimit: Mark? = null
    @Synchronized fun speedLimit(session: DirectRouteSession, positive: Boolean) {
        lastSpeedLimit = Mark(session.traceTag, if (positive) "positive" else "clear", now())
    }

    @Synchronized fun speedLimitSnapshot(): String {
        val (source, status, time) = lastSpeedLimit ?: return "nav direct last_speed_limit=none_in_process"
        return "nav $source last_speed_limit=$status age_ms=${(now() - time).coerceAtLeast(0L)}"
    }

    @Synchronized fun road(session: DirectRouteSession, update: RoadUpdate) {
        beginCycle(session)
        mark("lanes=" + update.name.lowercase(java.util.Locale.ROOT))
    }

    private fun beginCycle(session: DirectRouteSession, reopen: Boolean = false) {
        if (session !== owner || (ended && reopen)) {
            marks.clear()
            owner = session
            ended = false
        }
    }

    @Synchronized fun skipped(session: DirectRouteSession, otherSource: Boolean) {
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
            NavigationState.DIRECT_SOURCE -> "route_off"
            "route_loading_no_metrics" -> "no_metrics_timeout"
            "navigation_disabled" -> "disabled"
            "direct_session_changed" -> "session_changed"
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
        if (marks.isEmpty()) return listOf("nav direct last_cycle=none_in_process")
        val at = now()
        val status = if (ended) "ended" else "observed"
        return buildList {
            add("nav $profile last_cycle=$status")
            // Inactive metrics can arrive after a timeout and start the next observed cycle.
            // Keep the preceding mode decision when it is not already in this cycle's marks.
            lastMode?.let { (source, key, time) ->
                if (source != profile || key !in marks) {
                    add("nav $source previous_cycle $key age_ms=${(at - time).coerceAtLeast(0L)}")
                }
            }
            for ((key, time) in marks) add("nav $profile last_cycle $key age_ms=${(at - time).coerceAtLeast(0L)}")
        }
    }

    private fun mode(key: String) {
        mark(key)
        lastMode = Mark(profile, key, marks.getValue(key))
    }

    private fun mark(key: String, refresh: Boolean = false) {
        if (!marks.containsKey(key)) {
            marks[key] = now()
            emit("nav $profile $key")
        } else if (refresh) {
            marks.remove(key)
            marks[key] = now()
        }
    }

    private companion object { val metrics = setOf("distance", "remaining_time", "arrival_time") }
}
