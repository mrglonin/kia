package kia.app.media.capture

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kia.app.core.AppLog
import kia.app.core.settings.AppSettings
import kia.app.media.domain.CallFeature
import kia.app.navigation.capture.DgisNotificationParser
import kia.app.navigation.capture.NavigationSourcePolicy
import kia.app.navigation.domain.NavigationFeature

class MediaNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        tuner.clear()
        connected = this
        MediaNotificationListener.scanActive(this)
    }

    override fun onListenerDisconnected() {
        if (connected === this) connected = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (connected === this) connected = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn?.packageName == RedPowerTuner.PACKAGE) {
            readTuner(sbn)
            return
        }
        if (MediaNotificationListener.handleCallNotification(this, sbn)) return
        MediaNotificationListener.handleNavigationNotification(this, sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn?.packageName == RedPowerTuner.PACKAGE) tuner.clear(sbn.key)
        if (AppSettings.mediaProfile(this) != AppSettings.MEDIA_PROFILE_REDPOWER &&
            sbn != null && CallNotificationParser.isCallLikePackage(sbn.getPackageName())) {
            CallFeature.get(this).reportEnded("notification removed " + sbn.getPackageName())
        }
        if (
            sbn != null &&
                DgisNotificationParser.isDgisPackage(sbn.getPackageName()) &&
                MediaNotificationListener.dgisIngressAllowed(this)
        ) {
            if (!MediaNotificationListener.scanActiveDgis(this)) {
                NavigationFeature.get(this).handleDgisNotificationRemoved(sbn.getPackageName())
            }
        }
    }

    private val tuner = RedPowerTuner()

    private fun readTuner(sbn: StatusBarNotification) {
        if (!AppSettings.universalMediaProfile(this)) return
        try {
            val extras = sbn.notification.extras
            tuner.posted(sbn.key, sbn.isOngoing, listOf(
                extras.getCharSequence(Notification.EXTRA_TITLE),
                extras.getCharSequence(Notification.EXTRA_TEXT),
                extras.getCharSequence(Notification.EXTRA_SUB_TEXT),
                extras.getCharSequence(Notification.EXTRA_INFO_TEXT),
            ))
        } catch (_: RuntimeException) {
            tuner.clear(sbn.key)
        }
    }

    companion object {
        internal fun redPowerTuner(): RedPowerTuner? = connected?.tuner

        @Volatile private var connected: MediaNotificationListener? = null

        /** Заголовок уведомления плеера или пустая строка. */
        internal fun mediaTitle(packageName: String?): String {
            val listener = connected ?: return ""
            return try {
                listener.activeNotifications.orEmpty()
                    .filter { it.packageName == packageName }
                    .map { it.notification.extras }
                    .firstOrNull { it.containsKey(Notification.EXTRA_MEDIA_SESSION) }
                    ?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            } catch (_: RuntimeException) { "" }
        }

        private const val IGNORED_LOG_MS: Long = 10000L
        private var lastIgnoredDgis: String = ""
        private var lastIgnoredDgisAt: Long = 0

        @JvmStatic
        fun scanActive(listener: MediaNotificationListener?) {
            if (listener == null) return
            MediaNotificationListener.scanActiveDgis(listener, scanTuner = true)
        }

        private fun scanActiveDgis(listener: MediaNotificationListener, scanTuner: Boolean = false): Boolean {
            try {
                val active: kotlin.Array<StatusBarNotification?>? =
                    listener.getActiveNotifications()
                if (active == null) return false
                var found: Boolean = false
                for (sbn: StatusBarNotification? in active) {
                    if (sbn?.packageName == RedPowerTuner.PACKAGE) {
                        if (listener === connected && scanTuner) listener.readTuner(sbn)
                        continue
                    }
                    found = found or MediaNotificationListener.handleCallNotification(listener, sbn)
                    found =
                        found or
                            MediaNotificationListener.handleNavigationNotification(listener, sbn)
                }
                return found
            } catch (e: Exception) {
                AppLog.line(listener, "Notification scan failed: " + e.javaClass.getSimpleName())
                return false
            }
        }

        private fun handleCallNotification(
            listener: MediaNotificationListener?,
            sbn: StatusBarNotification?,
        ): Boolean {
            if (listener == null || AppSettings.mediaProfile(listener) == AppSettings.MEDIA_PROFILE_REDPOWER) return false
            val parsed: CallNotificationParser.Parsed? = CallNotificationParser.parse(sbn)
            if (parsed == null) return false
            AppLog.line(
                listener,
                ("Call notification: " + parsed.source + " | " + parsed.name + " | " + parsed.phone),
            )
            CallFeature.get(listener).reportActive(parsed.name, parsed.phone, parsed.source)
            return true
        }

        private fun handleNavigationNotification(
            listener: MediaNotificationListener?,
            sbn: StatusBarNotification?,
        ): Boolean {
            if (listener == null || !MediaNotificationListener.dgisIngressAllowed(listener)) return false
            val parsed: DgisNotificationParser.Parsed? = DgisNotificationParser.parse(sbn)
            if (parsed == null) {
                MediaNotificationListener.logIgnoredDgis(listener, sbn)
                return false
            }
            AppLog.line(listener, "2GIS notification: " + parsed.raw)
            NavigationFeature.get(listener)
                .handleDgisNotification(
                    parsed.maneuver,
                    parsed.distance,
                    parsed.unit,
                    parsed.street,
                    parsed.raw,
                )
            return true
        }

        private fun dgisIngressAllowed(listener: MediaNotificationListener?): Boolean {
            return listener != null &&
                NavigationSourcePolicy.ingressAllowed(
                    AppSettings.navigationEnabled(listener),
                    AppSettings.navSourceMode(listener),
                    NavigationSourcePolicy.SOURCE_DGIS,
                )
        }

        private fun logIgnoredDgis(
            listener: MediaNotificationListener?,
            sbn: StatusBarNotification?,
        ) {
            if (
                listener == null ||
                    sbn == null ||
                    !DgisNotificationParser.isDgisPackage(sbn.getPackageName())
            ) {
                return
            }
            val raw: String? = DgisNotificationParser.rawSummary(sbn)
            if (raw!!.isEmpty()) return
            val now: Long = System.currentTimeMillis()
            if (
                raw.equals(MediaNotificationListener.lastIgnoredDgis) &&
                    now - MediaNotificationListener.lastIgnoredDgisAt <
                        MediaNotificationListener.IGNORED_LOG_MS
            )
                return
            MediaNotificationListener.lastIgnoredDgis = raw
            MediaNotificationListener.lastIgnoredDgisAt = now
            AppLog.line(listener, "2GIS notification ignored: " + raw)
        }
    }
}
