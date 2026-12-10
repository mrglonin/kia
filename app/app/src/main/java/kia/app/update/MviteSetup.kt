package kia.app.update

import kia.app.ui.KiaDialog

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import java.util.WeakHashMap
import kia.app.core.settings.AppSettings
import kia.app.update.mvite.MviteNavigatorCatalog
import kia.app.update.mvite.MviteNavigatorInstaller
import kia.app.update.mvite.MviteNavigatorInstallation

internal object MviteSetup {
    private const val REMOVE_NAVIGATOR = 52
    private val windows = WeakHashMap<Activity, KiaDialog>()

    fun show(a: Activity, useSource: () -> Unit) {
        if (a.isDestroyed || a.isFinishing || windows[a]?.isShowing == true) return
        val dialog = KiaDialog(a, "Навигация mVite")
        val selected = AppSettings.navSourceMode(a) == AppSettings.NAV_SOURCE_MVITE
        dialog.card("Источник в Kia").text =
            if (selected) "mVite выбран" else "Сейчас выбран ${AppSettings.navSourceLabel(a)}"
        if (!selected) {
            dialog.action("Использовать mVite") {
                dialog.dismiss()
                useSource()
            }
        }
        dialog.action("Установить или переустановить mVite", primary = selected) {
            MviteNavigatorInstaller.show(a)
        }
        dialog.action("Удалить mVite", primary = false) {
            removeNavigator(a)
        }
        windows[a] = dialog
        dialog.setOnDismissListener { windows.remove(a) }
        dialog.show()
    }

    fun onDestroy(a: Activity) {
        windows.remove(a)?.dismiss()
        MviteNavigatorInstaller.onDestroy(a)
    }

    @Suppress("DEPRECATION")
    private fun removeNavigator(a: Activity) {
        val unavailable = when (MviteNavigatorInstallation.read(a.packageManager)) {
            MviteNavigatorInstallation.MISSING -> "mVite не установлен."
            MviteNavigatorInstallation.OTHER -> "Установлена другая сборка Яндекс Навигатора."
            MviteNavigatorInstallation.UNKNOWN -> "Не удалось подтвердить, что установлена сборка mVite."
            MviteNavigatorInstallation.VERIFIED -> null
        }
        if (unavailable != null) {
            Toast.makeText(a, unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val uri = Uri.fromParts("package", MviteNavigatorCatalog.NAV_PACKAGE, null)
        val intent = Intent(Intent.ACTION_UNINSTALL_PACKAGE, uri)
            .putExtra(Intent.EXTRA_RETURN_RESULT, true)
        try {
            a.startActivityForResult(intent, REMOVE_NAVIGATOR)
        } catch (_: Exception) {
            Toast.makeText(a, "Не удалось открыть системное окно удаления.", Toast.LENGTH_SHORT).show()
        }
    }

    fun onActivityResult(a: Activity, code: Int, result: Int): Boolean =
        code == REMOVE_NAVIGATOR || MviteNavigatorInstaller.onActivityResult(a, code, result)
}
