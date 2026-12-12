package kia.app.navigation.domain

import kia.app.navigation.capture.NavigationSourcePolicy

/** A road limit received in this process, timestamped independently of other navigation data. */
class DashboardRoadSpeedLimit
private constructor(source: Int, kmh: Int, observedAt: Long, changedAt: Long, private val directLiveAt: Long? = null) {
    @JvmField val source: Int
    private val kmh: Int
    private val observedAt: Long
    @JvmField val changedAt: Long

    init {
        this.source = source
        this.kmh = kmh
        this.observedAt = observedAt
        this.changedAt = changedAt
    }

    fun observe(source: Int, kmh: Int, now: Long): DashboardRoadSpeedLimit {
        if (kmh <= 0 || kmh > 255 || now < 0) return DashboardRoadSpeedLimit.NONE
        val change: Long = if (this.source == source && valueAt(now) == kmh) changedAt else now
        return DashboardRoadSpeedLimit(source, kmh, now, change)
    }

    fun observe(source: Int, rawKmh: String?, now: Long): DashboardRoadSpeedLimit {
        // The supported integrations supply km/h as a number. Do not extract a number
        // from an unrelated string or turn a malformed negative limit into a sign.
        if (rawKmh == null) return DashboardRoadSpeedLimit.NONE
        try {
            return observe(source, Integer.parseInt(rawKmh.trim()), now)
        } catch (e: NumberFormatException) {
            return DashboardRoadSpeedLimit.NONE
        }
    }

    // Used only for the dashboard, and only for a real sign received on an active direct route.
    internal fun onActiveDirectSign(): DashboardRoadSpeedLimit =
        if (source == NavigationSourcePolicy.SOURCE_DIRECT && kmh > 0)
            DashboardRoadSpeedLimit(source, kmh, observedAt, changedAt, observedAt)
        else this

    internal fun onDirectRouteUpdate(now: Long): DashboardRoadSpeedLimit {
        val previous = directLiveAt ?: return this
        return if (now > previous && remainingMs(now) > 0)
            DashboardRoadSpeedLimit(source, kmh, observedAt, changedAt, now)
        else this
    }

    // A recent sign can precede the new turn. Allow its original 12s without borrowing any
    // freshness from the previous road or subsequent speed / ETA packets.
    internal fun endDirectRoadContext(): DashboardRoadSpeedLimit =
        if (directLiveAt == null) this else DashboardRoadSpeedLimit(source, kmh, observedAt, changedAt)

    fun remainingMs(now: Long): Long {
        if (kmh == 0 || now < observedAt) return 0L
        val live = directLiveAt ?: return (RoadSpeedLimitRepeatPolicy.FRESH_MS - (now - observedAt)).coerceAtLeast(0L)
        if (now < live) return 0L
        return minOf(DIRECT_SIGN_MAX_MS - (now - observedAt), DIRECT_SILENCE_MS - (now - live)).coerceAtLeast(0L)
    }

    fun valueAt(now: Long): Int {
        return if (remainingMs(now) > 0) kmh else 0
    }

    companion object {
        private const val DIRECT_SILENCE_MS = 25_000L
        private const val DIRECT_SIGN_MAX_MS = 60_000L
        @JvmField val NONE: DashboardRoadSpeedLimit = DashboardRoadSpeedLimit(0, 0, 0L, 0L)
    }
}
