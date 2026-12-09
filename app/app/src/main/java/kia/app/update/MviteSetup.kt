package kia.app.update

import kia.app.ui.KiaDialog

import android.app.Activity
import android.content.Context
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import com.hoho.android.usbserial.driver.UsbSerialProber
import java.util.WeakHashMap
import kia.app.protocol.adapter.AdapterGateway
import kia.app.update.mvite.MviteNavigatorInstaller
import kia.app.update.mvite.NavigatorPanel

internal object MviteSetup {
    private val windows = WeakHashMap<Activity, KiaDialog>()
    private val panels = WeakHashMap<Activity, NavigatorPanel>()

    private fun attached(a: Activity): Boolean? = try {
        (a.getSystemService(Context.USB_SERVICE) as? UsbManager)?.deviceList?.values?.any {
            UsbSerialProber.getDefaultProber().probeDevice(it) != null
        }
    } catch (_: SecurityException) { null }

    fun show(a: Activity) {
        if (a.isDestroyed || a.isFinishing || windows[a]?.isShowing == true) return
        val dialog = KiaDialog(a, "Навигация mVite")
        val nav = NavigatorPanel(a, dialog)
        val adapter = dialog.card("USB-адаптер")
        dialog.note("Для вывода на приборку нужна версия mVite с поддержкой Kia.", 2)
        dialog.action("Открыть облачный каталог") { MviteNavigatorInstaller.show(a) }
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

    fun onActivityResult(a: Activity, code: Int, result: Int): Boolean =
        MviteNavigatorInstaller.onActivityResult(a, code, result)
}
