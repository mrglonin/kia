package kia.app.navigation.domain

/** Only exact left/right maneuvers have a confirmed branch without a sign or map. */
internal fun ynkTurnBackground(maneuver: String): String? = when (maneuver) {
    "context_ra_turn_left" -> "context_ra_gray_left"
    "context_ra_turn_right" -> "context_ra_gray_right"
    else -> null
}

/**
 * A route light before a distant maneuver can anchor an intermediate straight arrow.
 * Only signs or a matching road layout can supply additional branches.
 */
internal class YnkStraightPassage {
    private var light: Int? = null
    private var received = 0L
    var holding = false
        private set
    val lightMeters get() = light
    private var main: String? = null
    private var nearest = Int.MAX_VALUE
    private var confirmedRoad: String? = null

    fun clear() {
        light = null
        release()
    }

    private fun release() {
        holding = false
        main = null
        confirmedRoad = null
        nearest = Int.MAX_VALUE
    }

    /** Return true when a previously visible hint must be re-evaluated, even on an empty list. */
    fun updateLight(meters: Int?, now: Long): Boolean {
        val refresh = holding
        if (meters == null || meters < 0 || now - received !in 0L until FRESH_MS ||
            meters.toLong() > nearest.toLong() + JITTER) release()
        light = meters?.takeIf { it >= 0 }
        received = now
        if (holding && meters != null) nearest = minOf(nearest, meters)
        return refresh
    }

    fun select(
        candidate: YnkLaneHint?, maneuver: String, mainMeters: Float, limit: Int, now: Long, blocked: Boolean = false,
    ): YnkLaneHint? {
        val ahead = light
        if (limit <= 0 || ahead == null || now - received !in 0L until FRESH_MS ||
            !mainMeters.isFinite() || ahead > limit + MAX_OFFSET || mainMeters <= ahead + TURN_MARGIN ||
            candidate != null && candidate.maneuver != FORWARD) {
            release()
            return candidate
        }
        if (holding && main != maneuver) {
            clear()
            return candidate
        }
        if (candidate == null && (blocked || maneuver != FORWARD && ynkTurnBackground(maneuver) == null)) {
            release()
            return null
        }
        if (!holding) {
            // A zero may mean a missing position in YNK. Only finish a known approach at zero.
            if (candidate == null) {
                if (ahead !in 1..limit) return null
            } else if (candidate.meters !in 1..limit + 20 ||
                ahead - candidate.meters !in -JITTER..MAX_OFFSET) return candidate
            holding = true
            nearest = ahead
            main = maneuver
        }
        // Do not copy a preceding or following intersection's layout over the signal.
        // Lanes precedes TrafficLights in each YNK batch. Keep an identical, still visible
        // sign while its distance updates first. Clear the side branches on the first empty sign.
        val same = candidate?.takeIf {
            ahead - it.meters in -JITTER..MAX_OFFSET || it.grayRoad == confirmedRoad && it.meters < ahead
        }
        confirmedRoad = same?.grayRoad?.takeIf { it.isNotEmpty() }
        val meters = maxOf(1, ahead)
        return YnkLaneHint(FORWARD, confirmedRoad ?: "context_ra_gray_straight",
            meters, YnkLaneGuide.progress(meters, limit))
    }

    companion object {
        private const val FORWARD = "context_ra_forward"
        private const val JITTER = 10
        private const val MAX_OFFSET = 40
        private const val TURN_MARGIN = 40
        // YNK repeats the current state roughly every 15 s even while stationary.
        const val FRESH_MS = 20_000L
    }
}
