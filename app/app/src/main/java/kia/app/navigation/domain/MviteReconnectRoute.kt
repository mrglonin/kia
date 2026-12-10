package kia.app.navigation.domain

import kia.app.protocol.adapter.MviteReconnectStatus
import kia.app.protocol.adapter.MviteRouteSession

/** Preserve the logical route while its sender is pinned to a disconnected USB epoch. */
internal class MviteReconnectRoute {
    enum class Action { RESET, WAIT, REBIND, SEND_STOP }

    fun action(mviteSelected: Boolean, activeMviteRoute: Boolean, ready: MviteRouteSession?,
               status: MviteReconnectStatus, previous: MviteRouteSession? = null): Action {
        val stop = !activeMviteRoute && needsStop(previous)
        if (!mviteSelected || (!activeMviteRoute && !stop)) return Action.RESET
        return when (status) {
            MviteReconnectStatus.NONE -> Action.RESET
            MviteReconnectStatus.WAITING -> Action.WAIT
            MviteReconnectStatus.SAME_ADAPTER -> when {
                ready == null || ready.usbEpoch <= 0 -> Action.RESET
                stop -> Action.SEND_STOP
                else -> Action.REBIND
            }
        }
    }

    // Generic ETA, cached roundabout exits and periodic redraws can all request a maneuver.
    // Only a fresh maneuver from this very USB session may reopen its visual output.
    private var awaitingManeuver: MviteRouteSession? = null
    fun rebound(session: MviteRouteSession) { awaitingManeuver = session }
    fun holdsVisual(session: MviteRouteSession?): Boolean = session != null && session === awaitingManeuver
    fun freshManeuver(session: MviteRouteSession): Boolean {
        if (!holdsVisual(session)) return false
        awaitingManeuver = null
        return true
    }
    // Only the old session is kept, never a queued command. Its existing watchdog proof
    // bounds the lifetime and restricts the eventual OFF to the same verified adapter.
    private var stopped: MviteRouteSession? = null
    fun endedWhileWaiting(old: MviteRouteSession) { stopped = old }
    fun needsStop(old: MviteRouteSession?): Boolean = old != null && stopped === old
    fun cancel() { awaitingManeuver = null; stopped = null }
}
