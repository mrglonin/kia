package kia.app.update

/** A disconnected adapter never represents an active entitlement. */
internal object MviteLicensePresentation {
    fun text(state: String, uid: String?): String {
        val status = when (state) {
            "disconnected" -> "Адаптер не подключён. Подключите его для вывода маршрута на приборку."
            "waiting_usb" -> "Адаптер подключён. Ждём доступа к USB."
            "usb_unknown" -> "Не удалось определить состояние USB."
            "changing", "checking" -> "Проверяем лицензию адаптера…"
            "firmware_update" -> "Идёт обновление прошивки. Проверка лицензии приостановлена."
            "licensed" -> "Лицензия подтверждена адаптером."
            "unlicensed" -> "На этом адаптере нет лицензии mVite."
            "no_reply" -> "Адаптер не ответил на запрос лицензии."
            else -> "Лицензия пока не подтверждена."
        }
        return if (!uid.isNullOrBlank() && state in setOf("checking", "licensed", "unlicensed", "no_reply"))
            "$status\nID адаптера — $uid" else status
    }
}
