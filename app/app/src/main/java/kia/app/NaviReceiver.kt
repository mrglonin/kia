package kia.app

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import kia.app.navigation.capture.DirectMviteIngress
import kia.app.navigation.capture.MviteNavigationMessage
import kia.app.navigation.capture.MviteSenderPolicy

/** Component name is a public contract. The manifest requires a publisher-owned signature permission. */
class NaviReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != MviteNavigationMessage.ACTION ||
            (intent.component != ComponentName(context, javaClass) && intent.`package` != context.packageName) ||
            !MviteSenderPolicy.signedPermission(context.packageManager)) return
        if (Build.VERSION.SDK_INT >= 34 && sentFromUid >= 0 &&
            !MviteSenderPolicy.sender(context.packageManager, sentFromUid, sentFromPackage)) return
        DirectMviteIngress.accept(context) { intent.getStringExtra("payload") }
    }
}

/** The plain mVite broadcast may only update the tablet when Android hides its sender. */
class AttributedNaviReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != MviteNavigationMessage.ACTION ||
            (intent.component != ComponentName(context, javaClass) && intent.`package` != context.packageName)) return
        // A package-targeted broadcast also reaches NaviReceiver when the sender owns the scope.
        // Use just that protected path, even when modern Android discloses the sender as well.
        if (intent.`package` == context.packageName && MviteSenderPolicy.signedPermission(context.packageManager)) return
        val uid = if (Build.VERSION.SDK_INT >= 34) sentFromUid else -1
        val name = if (Build.VERSION.SDK_INT >= 34) sentFromPackage else null
        when {
            uid >= 0 && MviteSenderPolicy.sender(context.packageManager, uid, name) ->
                DirectMviteIngress.accept(context) { intent.getStringExtra("payload") }
            uid < 0 && MviteSenderPolicy.trustedNavigatorInstalled(context.packageManager) ->
                DirectMviteIngress.acceptUnattributed(context) { intent.getStringExtra("payload") }
            else -> DirectMviteIngress.unverified(context)
        }
    }
}
