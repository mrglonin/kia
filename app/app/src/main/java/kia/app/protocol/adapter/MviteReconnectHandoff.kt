package kia.app.protocol.adapter

internal enum class MviteReconnectStatus { NONE, WAITING, SAME_ADAPTER }

/** Accessed under the gateway lock. No route data, output frames or adapter IDs go to disk. */
internal class MviteReconnectHandoff {
    private var origin = 0L
    private var uid: String? = null
    private val anchors = mutableMapOf<MviteRouteSession, Long>()

    fun clear() {
        origin = 0L
        uid = null
        anchors.clear()
    }

    fun watchdogReopened(session: MviteRouteSession?, epoch: Long, precedingOrigin: Long, confirmedUid: String?, now: Long) {
        expire(now)
        // A second watchdog reopen can precede the next navigation event. Carry anchors across
        // it only if the intermediate USB session actually reported the same adapter identity.
        if (origin == 0L || origin != precedingOrigin || epoch != origin + 1 || confirmedUid != uid) clear()
        if (confirmedUid == null || epoch <= 0L) {
            clear()
            return
        }
        origin = epoch
        uid = confirmedUid
        if (session?.usbEpoch == epoch) anchors[session] = now
    }

    fun status(previous: MviteRouteSession, transportOrigin: Long, ready: Long, currentUid: String?,
               candidateIsCurrent: Boolean, now: Long): MviteReconnectStatus {
        expire(now)
        if (origin != transportOrigin || (ready > 0L && ready != origin + 1) ||
            (currentUid != null && uid != currentUid)) clear()
        if (previous !in anchors) return MviteReconnectStatus.NONE
        return if (ready > 0L && currentUid != null && candidateIsCurrent) MviteReconnectStatus.SAME_ADAPTER
            else MviteReconnectStatus.WAITING
    }

    private fun expire(now: Long) {
        anchors.entries.removeAll { now - it.value !in 0L until 90_000L }
    }
}
