package kia.app.navigation.capture

import kia.app.protocol.adapter.DirectRouteSession

/** У каждого входа свой декодер. Общий код режима 3 сохраняется для прежних настроек. */
internal enum class DirectNavProfile(val decoder: NavigationEventDecoder) {
    YNK(YnkDecoder),
    MVITE(MviteDecoder);

    fun accepts(enabled: Boolean, mode: Int, ynkProfile: Boolean): Boolean =
        NavigationSourcePolicy.ingressAllowed(enabled, mode, NavigationSourcePolicy.SOURCE_DIRECT) &&
            (this == YNK) == ynkProfile

    fun owns(session: DirectRouteSession): Boolean = (this == YNK) == session.ynkProfile
}
