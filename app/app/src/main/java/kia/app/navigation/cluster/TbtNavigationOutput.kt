package kia.app.navigation.cluster

import kia.app.navigation.capture.YnkTbtIcon
import kia.app.protocol.adapter.AdapterProtocol

internal class TbtNavigationOutput {
    private var sign: String? = null
    private var icon: YnkTbtIcon? = null

    /** A later ExitNumber may refine the identity without replacing the roundabout entry. */
    fun select(maneuver: String?, detail: YnkTbtIcon?): Boolean {
        val changed = icon != detail || (detail != null && sign != maneuver)
        icon = detail
        sign = if (detail == null) null else maneuver
        return changed
    }

    fun maneuver(imageId: String?, distance: Float, km: Boolean, progressBucket: Int): ByteArray? {
        val selected = icon
        if (selected != null && imageId != null && (imageId == sign ||
            (sign == "context_ra_in_circular_movement" && imageId.startsWith("context_ra_roundabout_exit_")))) {
            return AdapterProtocol.maneuverExact(selected.glyph, 0, 0, 0, distance, km, progressBucket)
        }
        return AdapterProtocol.maneuver(imageId, distance, km, true, progressBucket)
    }

}
