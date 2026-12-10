package kia.app.update.mvite

import kia.app.ui.KiaDialog

import android.app.Activity
import android.content.Context
import java.util.concurrent.Executors

/** Installed identity is read offline; loading the cloud catalogue requires a button press. */
internal class NavigatorPanel(
    private val activity: Activity,
    private val dialog: KiaDialog,
    private val onInstallation: (MviteNavigatorInstallation) -> Unit,
) {
    private val status = dialog.card("Яндекс Навигатор").apply { text = "Проверяем версию…" }
    private var generation = 0
    fun refresh() {
        val seq = ++generation
        val app = activity.applicationContext
        reader.execute {
            val installation = MviteNavigatorInstallation.read(app.packageManager)
            val result = when (installation) {
                MviteNavigatorInstallation.MISSING -> "mVite не установлен"
                MviteNavigatorInstallation.OTHER -> "Установлена другая сборка Яндекс Навигатора"
                MviteNavigatorInstallation.UNKNOWN -> "Не удалось проверить подпись Навигатора"
                MviteNavigatorInstallation.VERIFIED -> runCatching {
                    val info = InstalledApkInfo.read(app, MviteNavigatorCatalog.NAV_PACKAGE)
                    val saved = app.getSharedPreferences("navigator-build", Context.MODE_PRIVATE)
                    val name = saved.getString("name", null)?.takeIf {
                        info.sourceSha256.isNotEmpty() && saved.getString("sha", "") == info.sourceSha256
                    }
                    check(info.installed)
                    installationLabel(info, name)
                }.getOrDefault("Подпись mVite подтверждена · версия не определена")
            }
            activity.runOnUiThread {
                if (seq == generation && dialog.isShowing && !activity.isFinishing && !activity.isDestroyed) {
                    status.text = result
                    onInstallation(installation)
                }
            }
        }
    }

    companion object {
        private val reader = Executors.newSingleThreadExecutor()
        private val modInName = Regex("""(?i)MVite[_. -]+(\d+(?:[._]\d+)*(?:-[a-z]+)?)(?=[_. ]|$)""")

        internal fun installationLabel(info: InstalledApkInfo, catalogName: String?): String {
            if (!info.installed) return "Не установлен"
            val mod = when {
                info.sourceSha256 == MviteNavigatorCatalog.REFERENCE_SHA -> "mVite 1.4-i"
                !catalogName.isNullOrEmpty() && info.sourceSha256.isNotEmpty() ->
                    modInName.find(catalogName)?.groupValues?.get(1)?.replace('_', '.')?.let { "mVite $it" } ?: "сборка из каталога"
                else -> "версия mVite неизвестна"
            }
            return "${info.versionName} · $mod"
        }
    }
}
