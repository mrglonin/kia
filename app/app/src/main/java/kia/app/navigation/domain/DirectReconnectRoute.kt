package kia.app.navigation.domain

import kia.app.protocol.adapter.DirectReconnectStatus
import kia.app.protocol.adapter.DirectRouteSession

/** Preserve the logical route while its sender is pinned to a disconnected USB epoch. */
internal class DirectReconnectRoute {
    enum class Action { RESET, WAIT, REBIND, SEND_STOP }

    fun action(directSelected: Boolean, activeDirectRoute: Boolean, ready: DirectRouteSession?,
               status: DirectReconnectStatus, previous: DirectRouteSession? = null): Action {
        if (previous != null && ready != null && previous.ynkProfile != ready.ynkProfile) return Action.RESET
        val stop = !activeDirectRoute && needsStop(previous)
        if (!directSelected || (!activeDirectRoute && !stop)) return Action.RESET
        return when (status) {
            DirectReconnectStatus.NONE -> Action.RESET
            DirectReconnectStatus.WAITING -> Action.WAIT
            DirectReconnectStatus.SAME_ADAPTER -> when {
                ready == null || ready.usbEpoch <= 0 -> Action.RESET
                stop -> Action.SEND_STOP
                else -> Action.REBIND
            }
        }
    }

    // Generic ETA, cached roundabout exits and periodic redraws can all request a maneuver.
    // Only a fresh maneuver from this very USB session may reopen its visual output.
    private var awaitingManeuver: DirectRouteSession? = null
    fun rebound(session: DirectRouteSession) { awaitingManeuver = session }
    fun holdsVisual(session: DirectRouteSession?): Boolean = session != null && session === awaitingManeuver
    fun freshManeuver(session: DirectRouteSession): Boolean {
        if (!holdsVisual(session)) return false
        awaitingManeuver = null
        return true
    }
    // Only the old session is kept, never a queued command. Its existing watchdog proof
    // bounds the lifetime and restricts the eventual OFF to the same verified adapter.
    private var stopped: DirectRouteSession? = null
    fun endedWhileWaiting(old: DirectRouteSession) { stopped = old }
    fun needsStop(old: DirectRouteSession?): Boolean = old != null && stopped === old
    fun cancel() { awaitingManeuver = null; stopped = null }
}
