package kia.app

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import kia.app.navigation.capture.DirectMviteIngress
import kia.app.navigation.capture.MviteNavigationMessage

/** Component name is a public contract. mVite sends a package-targeted broadcast with a "payload" extra. */
class NaviReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != MviteNavigationMessage.ACTION ||
            (intent.component != ComponentName(context, javaClass) && intent.`package` != context.packageName)) return
        if (kia.app.core.settings.AppSettings.ynkProfile(context)) return
        DirectMviteIngress.accept(context) { intent.getStringExtra("payload") }
    }
}
