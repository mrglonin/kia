package kia.app.navigation.domain

/**
 * YNK emits distance, duration and arrival as separate events in that order.
 * Keep the first deadline on a busy route. The caller reads the latest values
 * from the active route when the deadline expires, never from a cached payload.
 */
internal class YnkEtaDelivery {
    data class Distance(val value: Float, val km: Boolean)
    data class Clock(val hour: Int, val minute: Int, val remaining: Boolean)
    enum class Result { UNCHANGED, WAIT, DISTANCE_ONLY, CLOCK, RETRY }

    private var sentDistance: Distance? = null
    var sentClock: Clock? = null
        private set
    var collecting = false
        private set
    private var initialClock: Clock? = null

    fun reset() {
        sentDistance = null
        sentClock = null
        collecting = false
        initialClock = null
    }

    fun update(
        distance: Distance?,
        clock: Clock?,
        distanceEvent: Boolean,
        timer: Boolean,
        writeDistance: (Distance) -> Boolean,
        writeClock: (Clock) -> Boolean,
    ): Result {
        val changed = distance != null && distance != sentDistance
        if (!timer && collecting && clock == initialClock) return Result.UNCHANGED
        if (!timer && !collecting && distanceEvent && changed) {
            collecting = true
            initialClock = clock
            return Result.WAIT
        }
        collecting = false
        initialClock = null
        val refresh = clock != null && (timer || clock != sentClock)
        if (clock == null) sentClock = null
        if (!refresh && !changed) return Result.UNCHANGED

        // A distance can replace the displayed time. A failed half must never
        // commit either key, and the next attempt must resend the entire pair.
        if (distance != null && !writeDistance(distance)) return Result.RETRY
        if (clock != null && !writeClock(clock)) return Result.RETRY
        sentDistance = distance
        sentClock = clock
        return if (clock == null) Result.DISTANCE_ONLY else Result.CLOCK
    }
}
