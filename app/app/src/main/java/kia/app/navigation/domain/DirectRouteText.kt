package kia.app.navigation.domain

/** A transient status can contain either a street name or guidance. Keep it separate from road metadata. */
internal class DirectRouteText {
    private var status = ""
    var afterRoad = ""
        private set

    fun update(panel: String?, after: String?): Boolean {
        val previousStatus = status
        val previousAfter = afterRoad
        if (panel != null) status = panel
        if (after != null) afterRoad = after
        return previousStatus != status || previousAfter != afterRoad
    }

    fun clear() { status = ""; afterRoad = "" }

    fun forMode(mode: Int, speed: String, metrics: String): String = when (mode) {
        1 -> afterRoad.ifBlank { metrics }
        2 -> metrics
        3 -> speed.ifBlank { status.ifBlank { afterRoad.ifBlank { metrics } } }
        else -> status.ifBlank { afterRoad.ifBlank { metrics } }
    }
}
