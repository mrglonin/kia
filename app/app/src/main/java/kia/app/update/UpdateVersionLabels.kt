package kia.app.update

import android.content.Context
import android.content.pm.PackageManager
import kia.app.update.mvite.MviteNavigatorCatalog
import kia.app.update.mvite.currentNavigatorSigner

internal object UpdateVersionLabels {
    /** Подпись сборок YNK. Имя пакета у всех модов Навигатора общее, поэтому сборку узнаём по ней. */
    const val YNK_SIGNER = "a40da80a59d170caa950cf15c18c454d47a39b26989d8b640ecd745ba71bf5dc"
    private const val YNK_FIRST_VERSION_CODE = 800_010_000L

    fun isYnk(signer: String?, versionCode: Long): Boolean =
        signer == YNK_SIGNER && versionCode >= YNK_FIRST_VERSION_CODE

    @Suppress("DEPRECATION")
    fun readYnk(context: Context, release: String): String {
        val available = if (release.isBlank()) "" else " · выпуск $release"
        val info = try {
            context.packageManager.getPackageInfo(MviteNavigatorCatalog.NAV_PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES)
        } catch (_: PackageManager.NameNotFoundException) { return "Не установлен$available" }
        return if (isYnk(currentNavigatorSigner(info), info.longVersionCode)) "Установлен ${info.versionName}$available"
            else "Установлен другой Навигатор. Чтобы поставить YNK, сначала удалите его"
    }
}
