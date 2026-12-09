package kia.app.sunroof

/** The previous master switch always wins, including in old imported backups. */
internal data class SunroofOptions(val parking: Boolean, val movement: Boolean) {
    val enabled get() = parking || movement
    fun shows(kind: SunroofAlertPolicy.Kind?) = when (kind) {
        SunroofAlertPolicy.Kind.OPENING, SunroofAlertPolicy.Kind.CLOSING -> movement
        SunroofAlertPolicy.Kind.PARKING_WARNING -> parking
        else -> false
    }
    fun plays(kind: SunroofAlertPolicy.Kind?) = movement && shows(kind)
    companion object {
        fun fromLegacy(master: Boolean, parking: Boolean, transitionSound: Boolean) =
            SunroofOptions(master && parking, master && transitionSound)
        fun position(optionsEnabled: Boolean, connected: Boolean, known: Boolean, sameSession: Boolean, open: Boolean): Boolean? =
            if (optionsEnabled && connected && known && sameSession) open else null
    }
}
