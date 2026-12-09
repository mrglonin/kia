package kia.app.update

internal object MviteLicensePresentation {
    @JvmStatic
    fun title(connected: Boolean, status: Boolean?): String = when {
        !connected -> "MVite доступен без адаптера"
        status == null -> "Лицензия MVite не подтверждена"
        status -> "Лицензия MVite есть"
        else -> "Лицензии MVite нет"
    }
}
