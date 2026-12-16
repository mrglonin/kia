package kia.app.navigation.domain

/** У YNK допуск водителя уже учтён в SpeedLimit.Alarm. Значение знака остаётся исходным. */
internal class NavigationSpeedWarning {
    var directAlarm = false
        private set
    private var ynkLimitKmh = 0

    fun reset() {
        directAlarm = false
        ynkLimitKmh = 0
    }

    fun onYnkLimit(limitKmh: Int) {
        // Для нового знака YNK присылает отдельный Alarm, даже если его значение не изменилось.
        if (limitKmh != ynkLimitKmh || limitKmh <= 0) directAlarm = false
        ynkLimitKmh = limitKmh
    }

    fun onDirectAlarm(ynk: Boolean, active: Boolean) {
        directAlarm = active && (!ynk || ynkLimitKmh > 0)
    }

    fun exceeded(ynk: Boolean, currentKmh: Int?, limitKmh: Int?, fallback: Boolean): Boolean {
        if (ynk) return directAlarm && ynkLimitKmh == limitKmh
        if (currentKmh == null || limitKmh == null) return fallback
        return currentKmh > limitKmh
    }
}
