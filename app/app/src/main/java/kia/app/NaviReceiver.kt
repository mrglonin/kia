package kia.app

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import kia.app.navigation.capture.DirectNavIngress
import kia.app.navigation.capture.DirectNavProfile
import kia.app.navigation.capture.MviteDecoder

/** Component name is a public contract. mVite sends a package-targeted broadcast with a "payload" extra. */
class NaviReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != MviteDecoder.ACTION ||
            (intent.component != ComponentName(context, javaClass) && intent.`package` != context.packageName)) return
        DirectNavIngress.accept(context, DirectNavProfile.MVITE) { intent.getStringExtra("payload") }
    }
}
