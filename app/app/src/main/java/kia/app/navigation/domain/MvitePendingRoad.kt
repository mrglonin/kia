package kia.app.navigation.domain

import kia.app.navigation.capture.DirectNavigationUpdate
import kia.app.protocol.adapter.MviteRouteSession

/** mVite may announce an intersection's lanes immediately before its maneuver. */
internal class MvitePendingRoad {
    private data class Entry(val session: MviteRouteSession, val update: DirectNavigationUpdate, val at: Long)
    private var latest: Entry? = null

    fun update(session: MviteRouteSession, update: DirectNavigationUpdate, now: Long) {
        if (!update.replaceRoad) return
        latest = if ((update.road?.meters ?: 0) > 0) Entry(session, update, now) else null
    }

    fun take(session: MviteRouteSession, meters: Float, now: Long,
             representsManeuver: (DirectNavigationUpdate) -> Boolean): DirectNavigationUpdate? {
        val entry = latest ?: return null
        if (session !== entry.session || now - entry.at !in 0L..5_000L) {
            latest = null
            return null
        }
        if (entry.update.road?.accompanies(meters) != true || !representsManeuver(entry.update)) return null
        latest = null
        return entry.update
    }

    fun clear() { latest = null }
}
