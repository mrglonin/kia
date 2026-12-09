package kia.app.update

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import kia.app.R
import kia.app.core.AppIds
import kia.app.core.AppLog
import kia.app.core.StateStore
import kia.app.core.model.UpdateState
import kia.app.core.settings.AppSettings
import kia.app.entry.MainActivity

/** One system notification for the eligible releases. A catalog visit is always manual. */
object UpdateNotificationController {
    private const val CHANNEL = "kia_updates"
    private const val NOTIFICATION_ID = 23091

    @JvmStatic fun prepareChannel(context: Context?) {
        val app = context?.applicationContext ?: return
        try {
            val manager = app.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL) == null) {
                val channel = NotificationChannel(CHANNEL, "Обновления Kia", NotificationManager.IMPORTANCE_DEFAULT)
                channel.description = "Новые версии Kia CANBUS и Яндекс Core Bridge"
                manager.createNotificationChannel(channel)
            }
        } catch (error: RuntimeException) { AppLog.line(app, "Update channel failed: " + error.javaClass.simpleName) }
    }

    @JvmStatic fun canPost(context: Context): Boolean {
        return try {
            val app = context.applicationContext
            val manager = app.getSystemService(NotificationManager::class.java) ?: return false
            if (manager.getNotificationChannel(CHANNEL) == null) prepareChannel(app)
            manager.areNotificationsEnabled() &&
                (Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
                manager.getNotificationChannel(CHANNEL)?.importance?.let { it != NotificationManager.IMPORTANCE_NONE } == true
        } catch (_: RuntimeException) { false }
    }

    private fun offers(app: Context, state: UpdateState): NotificationOffers {
        val allowNav = AppSettings.navSourceMode(app) != AppSettings.NAV_SOURCE_MVITE
        fun key(active: Boolean, isKia: Boolean) = if (active && !UpdateOffers.isDismissed(app, state, isKia))
            UpdateOffers.versionKey(state, isKia).takeIf { it.isNotBlank() } else null
        return NotificationOffers(key(state.appAvailable, true), key(allowNav && state.navigatorAvailable, false))
    }

    internal fun visibleToken(app: Context, state: UpdateState) = offers(app, state).token

    @JvmStatic @Synchronized fun refresh(context: Context?) {
        val app = context?.applicationContext ?: return
        val state = StateStore.updates()
        val available = offers(app, state)
        val checking = state.appChecking || (AppSettings.navSourceMode(app) != AppSettings.NAV_SOURCE_MVITE && state.navigatorChecking)
        val previous = UpdateRuntimeStore.lastNotifiedToken(app).orEmpty()
        val manager = app.getSystemService(NotificationManager::class.java) ?: return
        val kiaFresh = available.kia != null && !UpdateOffers.wasAnnounced(app, state, true)
        val navFresh = available.core != null && !UpdateOffers.wasAnnounced(app, state, false)
        // A manual dismissal wins even when another check is currently running.
        val dismissing = (state.appAvailable && UpdateOffers.isDismissed(app, state, true)) ||
            (state.navigatorAvailable && UpdateOffers.isDismissed(app, state, false))
        val delivery = available.delivery(previous, checking && !dismissing, kiaFresh || navFresh) {
            try { manager.activeNotifications.any { it.id == NOTIFICATION_ID } } catch (_: RuntimeException) { false }
        }
        if (delivery == NotificationOffers.Delivery.KEEP) return
        if (delivery == NotificationOffers.Delivery.CANCEL) {
            UpdateOverlayController.cancelUpdate(app)
            if (previous.isNotBlank()) {
                try { manager.cancel(NOTIFICATION_ID) } catch (_: RuntimeException) {}
                UpdateRuntimeStore.resetPostedNotification(app)
            }
            return
        }
        if (!canPost(app)) return
        val fresh = delivery == NotificationOffers.Delivery.ANNOUNCE
        try {
            val appName = if (available.kia != null) AppUpdateController.releaseNameFor(state).trim().take(64) else ""
            val navName = if (available.core != null) state.navigatorVersion.trim().take(64) else ""
            val title = when {
                available.kia != null && available.core != null -> "Обновления Kia CANBUS и Яндекс Core Bridge"
                available.kia != null -> "Обновление Kia CANBUS"
                else -> "Обновление Яндекс Core Bridge"
            }
            val versions = listOfNotNull(
                if (available.kia != null) listOf("Kia CANBUS", appName).filter(String::isNotBlank).joinToString(" ") else null,
                if (available.core != null) listOf("Яндекс Core Bridge", navName).filter(String::isNotBlank).joinToString(" ") else null,
            ).joinToString(" · ")
            val notes = if (available.kia != null) AppUpdateController.releaseNotesFor(state).trim().take(240) else ""
            val body = listOf(versions, notes, "Откройте Kia, чтобы посмотреть обновление.").filter(String::isNotBlank).joinToString("\n")
            val intent = Intent(AppIds.ACTION_OPEN_UPDATES, null, app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val open = PendingIntent.getActivity(app, 91, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val notification = Notification.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_kia).setContentTitle(title).setContentText(if (notes.isBlank()) versions else notes.lineSequence().first())
                .setStyle(Notification.BigTextStyle().bigText(body)).setContentIntent(open)
                .setAutoCancel(true).setCategory(Notification.CATEGORY_STATUS)
                .setOnlyAlertOnce(!fresh)
                .build()
            manager.notify(NOTIFICATION_ID, notification)
            UpdateRuntimeStore.setLastNotifiedToken(app, available.token)
            if (available.kia != null) UpdateOffers.markAnnounced(app, state, true)
            if (available.core != null) UpdateOffers.markAnnounced(app, state, false)
            if (fresh) UpdateOverlayController.showWhenEligible(app, available.token)
        } catch (error: RuntimeException) { AppLog.line(app, "Update notification failed: " + error.javaClass.simpleName) }
    }
}

internal data class NotificationOffers(val kia: String?, val core: String?) {
    // Lengths keep arbitrary version strings unambiguous, even when they contain a delimiter.
    val token: String get() = if (kia == null && core == null) "" else
        "v2/${kia?.length ?: -1}/${kia.orEmpty()}/${core?.length ?: -1}/${core.orEmpty()}"
    enum class Delivery { KEEP, CANCEL, ANNOUNCE, QUIET_REPLACE }
    fun delivery(previous: String, checking: Boolean, fresh: Boolean, posted: () -> Boolean): Delivery =
        when (UpdateNotificationPolicy.action(kia != null, core != null, checking, false, token, previous)) {
            UpdateNotificationPolicy.Action.KEEP -> Delivery.KEEP
            UpdateNotificationPolicy.Action.CANCEL -> Delivery.CANCEL
            UpdateNotificationPolicy.Action.NOTIFY -> when {
                fresh -> Delivery.ANNOUNCE
                posted() -> Delivery.QUIET_REPLACE
                else -> Delivery.KEEP  // The user already saw it and cleared the system tray.
            }
        }
}
