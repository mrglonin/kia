package kia.app.navigation.domain

/** A transient status can contain either a street name or guidance. Keep it separate from road metadata. */
internal class DirectRouteText {
    private var status = ""
    private var sign: String? = null
    private var initialMeters = 0f
    private var closestMeters = 0f
    var afterRoad = ""
        private set

    fun update(panel: String?, after: String?): Boolean {
        val previousStatus = status
        val previousAfter = afterRoad
        if (panel != null) status = panel
        if (after != null) afterRoad = after
        return previousStatus != status || previousAfter != afterRoad
    }

    /** A turn can repeat with just a new distance. Its missing street is not a clear instruction. */
    fun maneuver(nextSign: String?, distance: Float, road: String?): Boolean {
        val changed = sign != null && (sign != nextSign ||
            (closestMeters == 0f && distance > 0f) ||
            ManeuverProgressRolloverPolicy.shouldStartNewEvent(initialMeters, closestMeters, distance))
        if (sign == null || changed) {
            initialMeters = distance
            closestMeters = distance
        } else closestMeters = minOf(closestMeters, distance)
        sign = nextSign
        if (road != null) afterRoad = road else if (changed) afterRoad = ""
        return changed
    }

    fun clear() {
        status = ""
        afterRoad = ""
        sign = null
        initialMeters = 0f
        closestMeters = 0f
    }

    fun forMode(mode: Int, speed: String, metrics: String): String = when (mode) {
        1 -> afterRoad.ifBlank { metrics }
        2 -> metrics
        3 -> speed.ifBlank { status.ifBlank { afterRoad.ifBlank { metrics } } }
        else -> status.ifBlank { afterRoad.ifBlank { metrics } }
    }
}
