package kia.app.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.view.View
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kia.app.R
import kia.app.update.UpdateOverlayController

/** Only these fixed labels can leave Kia. Dialog bodies, route data, filenames and identifiers stay inside. */
internal enum class PopupPurpose(val label: String?) {
    NAVIGATION("Навигация mVite"), UPDATES("Обновление Kia"), INFO("Окно Kia"), PRIVATE(null)
}

internal object KiaPopupPresenter {
    private data class Entry(val dialog: WeakReference<Dialog>, val purpose: PopupPurpose, val token: String)
    private class Host {
        val entries = mutableListOf<Entry>()
        var userLeft = false
        var systemTransition = false
    }
    private val hosts = WeakHashMap<Activity, Host>()
    private var seq = 0L
    private fun state(a: Activity) = hosts.getOrPut(a) { Host() }

    fun track(a: Activity, dialog: Dialog, purpose: PopupPurpose) {
        val window = dialog.window ?: return
        val state = state(a)
        state.entries.removeAll { it.dialog.get() == null || it.dialog.get() === dialog }
        state.entries.add(Entry(WeakReference(dialog), purpose, "dialog-${++seq}"))
        window.decorView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                v.removeOnAttachStateChangeListener(this)
                hosts[a]?.entries?.removeAll { it.dialog.get() == null || it.dialog.get() === dialog }
            }
        })
    }

    fun mayPresentAutomatic(a: Activity): Boolean {
        val host = state(a)
        return !host.systemTransition && host.entries.none { it.dialog.get()?.isShowing == true }
    }

    fun resumed(a: Activity) {
        val host = state(a)
        host.userLeft = false
        host.systemTransition = false
        UpdateOverlayController.setForeground(a, true)
    }
    fun leaving(a: Activity) { state(a).userLeft = true }
    fun system(a: Activity) {
        state(a).systemTransition = true
        UpdateOverlayController.suppressForSystemTransition(a)
    }
    fun stopped(a: Activity) {
        val host = state(a)
        UpdateOverlayController.setForeground(a, false)
        if (!host.userLeft || host.systemTransition || a.isFinishing || a.isChangingConfigurations) return
        val top = host.entries.lastOrNull { it.dialog.get()?.isShowing == true } ?: return
        val label = top.purpose.label ?: return
        UpdateOverlayController.offerDialog(a, label, top.token)
    }
    fun destroyed(a: Activity) { hosts.remove(a); UpdateOverlayController.dismiss(a) }
}

/** Retains native alert semantics, including radio choices, edit controls and action listeners. */
internal class KiaAlertBuilder(private val host: Activity, private val purpose: PopupPurpose = PopupPurpose.INFO) :
    AlertDialog.Builder(host, R.style.KiaAlertTheme) {
    override fun create(): AlertDialog = super.create().also { KiaPopupPresenter.track(host, it, purpose) }
}
