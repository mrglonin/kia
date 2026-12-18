package kia.app.media.domain

import kia.app.core.settings.AppSettings

/** Keeps Android/UART media controls visible without leaking them into the legacy TEYES path. */
object MediaSettingsVisibilityPolicy {
    @JvmStatic
    fun showsUniversalControls(profile: Int): Boolean {
        return AppSettings.usesAndroidMediaSource(profile) ||
            profile == AppSettings.MEDIA_PROFILE_UART_REAL
    }

    @JvmStatic
    fun showsPlayerNotificationAccess(profile: Int): Boolean =
        profile == AppSettings.MEDIA_PROFILE_TEYES || showsUniversalControls(profile)

    @JvmStatic
    fun showsTimingControls(profile: Int): Boolean {
        return profile != AppSettings.MEDIA_PROFILE_REDPOWER && showsUniversalControls(profile)
    }

    @JvmStatic
    fun showsSourceReassertControl(profile: Int, expertMode: Boolean): Boolean {
        return profile != AppSettings.MEDIA_PROFILE_REDPOWER && showsUniversalControls(profile) && expertMode
    }
}
