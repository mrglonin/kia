package kia.app.update

import kia.app.ui.KiaDialog

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Toast
import com.hoho.android.usbserial.driver.UsbSerialProber
import java.util.WeakHashMap
import kia.app.core.settings.AppSettings
import kia.app.protocol.adapter.AdapterGateway
import kia.app.update.mvite.MviteNavigatorCatalog
import kia.app.update.mvite.MviteNavigatorInstaller
import kia.app.update.mvite.MviteNavigatorInstallation
import kia.app.update.mvite.NavigatorPanel

internal object MviteSetup {
    private const val REMOVE_NAVIGATOR = 52
    private val windows = WeakHashMap<Activity, KiaDialog>()
    private val panels = WeakHashMap<Activity, NavigatorPanel>()

    private fun attached(a: Activity): Boolean? = try {
        (a.getSystemService(Context.USB_SERVICE) as? UsbManager)?.deviceList?.values?.any {
            UsbSerialProber.getDefaultProber().probeDevice(it) != null
        }
    } catch (_: SecurityException) { null }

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
        val install = dialog.action("Установить mVite", primary = selected) {
            if (MviteNavigatorInstallation.read(a.packageManager) == MviteNavigatorInstallation.MISSING) {
                MviteNavigatorInstaller.show(a)
            } else panels[a]?.refresh()
        }.apply { visibility = View.GONE }
        val reinstall = dialog.action("Переустановить mVite", primary = selected) {
            if (MviteNavigatorInstallation.read(a.packageManager) == MviteNavigatorInstallation.VERIFIED) {
                MviteNavigatorInstaller.show(a)
            } else panels[a]?.refresh()
        }.apply { visibility = View.GONE }
        val remove = dialog.action("Удалить mVite", primary = false) {
            removeNavigator(a)
        }.apply { visibility = View.GONE }
        val nav = NavigatorPanel(a, dialog) { installation ->
            install.visibility =
                if (installation == MviteNavigatorInstallation.MISSING) View.VISIBLE else View.GONE
            val manageVisibility =
                if (installation == MviteNavigatorInstallation.VERIFIED) View.VISIBLE else View.GONE
            reinstall.visibility = manageVisibility
            remove.visibility = manageVisibility
        }
        val adapter = dialog.card("USB-адаптер и лицензия")
        val handler = Handler(Looper.getMainLooper())
        val refresh = object : Runnable {
            override fun run() {
                if (!dialog.isShowing || a.isFinishing || a.isDestroyed) return
                val reading = AdapterGateway.get(a).readMviteAdapter(attached(a))
                val text = MviteLicensePresentation.text(reading.state, reading.uid)
                if (adapter.text.toString() != text) adapter.text = text
                adapter.setTextColor(if (reading.state == "licensed") dialog.accent else dialog.ink)
                handler.postDelayed(this, 1500)
            }
        }
        windows[a] = dialog
        panels[a] = nav
        dialog.setOnDismissListener {
            handler.removeCallbacks(refresh)
            windows.remove(a)
            panels.remove(a)
        }
        dialog.show()
        nav.refresh()
        refresh.run()
    }

    fun onDestroy(a: Activity) {
        windows.remove(a)?.dismiss()
        panels.remove(a)
        MviteNavigatorInstaller.onDestroy(a)
    }

    fun onResume(a: Activity) { panels[a]?.refresh() }

    @Suppress("DEPRECATION")
    private fun removeNavigator(a: Activity) {
        if (MviteNavigatorInstallation.read(a.packageManager) != MviteNavigatorInstallation.VERIFIED) {
            panels[a]?.refresh()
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

    fun onActivityResult(a: Activity, code: Int, result: Int): Boolean {
        val handled = code == REMOVE_NAVIGATOR || MviteNavigatorInstaller.onActivityResult(a, code, result)
        if (handled) panels[a]?.refresh()
        return handled
    }
}
