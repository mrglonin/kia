package kia.app.update

import kia.app.navigation.domain.NavigationMotionPolicy.State

/** Checks conditions for a short passive hint, independently of the normal Android notification. */
internal object UpdateOverlayPolicy {
    const val DURATION_MS = 4_000L
    data class Conditions(
        val enabled: Boolean, val overlayGranted: Boolean, val notificationGranted: Boolean,
        val interactive: Boolean, val unlocked: Boolean, val kiaVisible: Boolean, val systemHandoff: Boolean,
        val navigating: Boolean, val warning: Boolean, val adapterConnected: Boolean, val motion: State,
    )
    fun allows(c: Conditions) = c.enabled && c.overlayGranted && c.notificationGranted && c.interactive &&
        c.unlocked && !c.kiaVisible && !c.systemHandoff && !c.navigating && !c.warning &&
        when(c.motion) {
            State.MOVING -> false
            State.STATIONARY -> true
            State.UNKNOWN -> !c.adapterConnected
        }
    fun active(now: Long, since: Long) = now >= since && now - since < DURATION_MS
    /** Arbitrary filenames, version descriptions, user fields or protocol values never enter the banner. */
    fun title(label: String): String = when (label) {
        "Навигация mVite" -> "Настройка mVite"
        "Обновление Kia", "Обновление KIA" -> "Обновление Kia"
        "Навигатор" -> "Настройка Навигатора"
        else -> "Открыто окно Kia"
    }
}
