package kia.app.navigation.capture

/** Each persisted selection enables exactly one navigator. Value zero was Auto before 394. */
object NavigationSourcePolicy {
    const val MODE_YANDEX: Int = 1
    const val MODE_DGIS: Int = 2
    /** Путь прямой навигации. Профиль YNK или mVite выбирается отдельно в AppSettings. */
    const val MODE_DIRECT: Int = 3

    const val SOURCE_NONE: Int = 0
    const val SOURCE_YANDEX: Int = 1
    const val SOURCE_DGIS: Int = 2
    const val SOURCE_DIRECT: Int = 3

    const val EVENT_PASSIVE: Int = 0
    const val EVENT_ROUTE_ACTIVE: Int = 1
    const val EVENT_ROUTE_END: Int = 2

    const val DECISION_DENY_DISABLED: Int = 0
    const val DECISION_DENY_SELECTED_SOURCE: Int = 1
    const val DECISION_ALLOW: Int = 3
    const val DECISION_ALLOW_CLAIM: Int = 4
    const val DECISION_ALLOW_RELEASE: Int = 5

    @JvmStatic
    fun normalizeStoredMode(value: Int) = if (validSource(value)) value else MODE_YANDEX

    @JvmStatic
    fun ingressAllowed(navigationEnabled: Boolean, selectedMode: Int, incomingSource: Int): Boolean =
        navigationEnabled && validSource(incomingSource) && selectedMode == incomingSource

    @JvmStatic
    fun decide(navigationEnabled: Boolean, selectedMode: Int, incomingSource: Int, event: Int): Int {
        if (!navigationEnabled) return DECISION_DENY_DISABLED
        if (!ingressAllowed(true, selectedMode, incomingSource)) return DECISION_DENY_SELECTED_SOURCE
        return when (event) {
            EVENT_ROUTE_ACTIVE -> DECISION_ALLOW_CLAIM
            EVENT_ROUTE_END -> DECISION_ALLOW_RELEASE
            else -> DECISION_ALLOW
        }
    }

    @JvmStatic
    fun sourceName(source: Int): String {
        if (source == NavigationSourcePolicy.SOURCE_YANDEX) return "yandex"
        if (source == NavigationSourcePolicy.SOURCE_DGIS) return "2gis"
        if (source == NavigationSourcePolicy.SOURCE_DIRECT) return "direct"
        return "none"
    }

    @JvmStatic
    fun decisionName(decision: Int): String {
        when (decision) {
            NavigationSourcePolicy.DECISION_DENY_DISABLED -> return "navigation_disabled"
            NavigationSourcePolicy.DECISION_DENY_SELECTED_SOURCE -> return "source_not_selected"
            NavigationSourcePolicy.DECISION_ALLOW_CLAIM -> return "claim"
            NavigationSourcePolicy.DECISION_ALLOW_RELEASE -> return "release"
            NavigationSourcePolicy.DECISION_ALLOW -> return "allow"
            else -> return "allow"
        }
    }

    @JvmStatic
    fun validSource(source: Int): Boolean {
        return source == NavigationSourcePolicy.SOURCE_YANDEX ||
            source == NavigationSourcePolicy.SOURCE_DGIS ||
            source == NavigationSourcePolicy.SOURCE_DIRECT
    }
}
