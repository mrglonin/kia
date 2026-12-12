package kia.app.core

import android.content.Context
import kia.app.core.model.NavigationState
import kia.app.core.settings.AppSettings
import kia.app.diagnostics.SupportEvents

/** Route data for YNK and mVite is session-local. SupportEvents projects fixed tokens only. */
internal object NavigationLog {
    internal fun sessionOnly(mode: Int, source: String?) =
        mode == AppSettings.NAV_SOURCE_DIRECT || source == NavigationState.DIRECT_SOURCE ||
            source == NavigationState.LEGACY_MVITE_SOURCE

    fun privateSession(context: Context?): Boolean =
        context != null && sessionOnly(AppSettings.navSourceMode(context), StateStore.navigation().source)

    fun line(context: Context?, value: String?) {
        if (privateSession(context)) { if (value != null) SupportEvents.appLog(value); return }
        AppLog.line(context, value)
    }

    fun navigation(context: Context?, value: String?) = AppLog.navigation(context, value)
}
