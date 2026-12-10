package kia.app.navigation.domain

import kia.app.protocol.adapter.MviteReconnectStatus
import kia.app.protocol.adapter.MviteRouteSession

/** Carries eligibility for a fresh route metric only. No former route content or TX is retained. */
internal class MviteReconnectRoute {
    private var origin: MviteRouteSession? = null

    val pending: Boolean get() = origin != null

    fun suspended(previous: MviteRouteSession, status: MviteReconnectStatus) {
        if (previous.usbEpoch > 0 && status != MviteReconnectStatus.NONE)
            origin = previous
    }

    fun canResume(candidate: MviteRouteSession, metrics: MvitePendingMetrics, now: Long,
                  statusOf: (MviteRouteSession, MviteRouteSession) -> MviteReconnectStatus): Boolean {
        val old = origin ?: return false
        val status = statusOf(old, candidate)
        if (status == MviteReconnectStatus.NONE) cancel()
        return status == MviteReconnectStatus.SAME_ADAPTER && candidate !== old && candidate.usbEpoch > 0 &&
            metrics.hasRouteEvidence(candidate, now)
    }

    fun cancel() { origin = null }
}
