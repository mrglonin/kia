package kia.app.diagnostics

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kia.app.core.settings.AppSettings
import kia.app.media.capture.MediaNotificationListener
import kia.app.update.NavigatorPackage

/** Read once when the user submits a report. Never enumerate installed apps or notifications. */
internal object AndroidSupportSnapshot {
    private val printableLabel = Regex("""[\p{L}\p{N}][\p{L}\p{N} ._+()/\-]*""")

    internal fun label(value: String?, max: Int): String =
        value?.takeIf { it.length in 1..max && printableLabel.matches(it) } ?: "unknown"

    internal fun packages(media: Int?, nav: Int?): List<String> = buildList {
        if (media != null && media != AppSettings.MEDIA_PROFILE_OFF) {
            add("ru.yandex.music")
            add("ru.yandex.radio")
            if (media == AppSettings.MEDIA_PROFILE_UNIVERSAL_ANDROID || media == AppSettings.MEDIA_PROFILE_UART_REAL)
                add("com.nw.radio")
            if (media == AppSettings.MEDIA_PROFILE_REDPOWER) {
                add("com.nwd.kernel")
                add("com.bt.bc03")
                add("com.nwd.android.phone")
                add("com.nwd.radio")
                add("com.nwd.android.music.ui")
            }
            if (media == AppSettings.MEDIA_PROFILE_TEYES) {
                add("com.teyes.music.widget")
                add("com.spd.media")
                add("com.spd.home")
            }
        }
        when (nav) {
            AppSettings.NAV_SOURCE_DIRECT, AppSettings.NAV_SOURCE_YANDEX -> add(NavigatorPackage.NAME)
            AppSettings.NAV_SOURCE_2GIS -> {
                add("ru.dublgis.dgismobile")
                add("ru.dublgis.dgismobile4preview")
            }
        }
    }

    fun events(context: Context): List<String> = buildList {
        add("device model=${label(Build.MODEL, 48)} android=${label(Build.VERSION.RELEASE, 24)}")
        val media = try { AppSettings.mediaProfile(context) } catch (_: RuntimeException) { null }
        val nav = try { AppSettings.navSourceMode(context) } catch (_: RuntimeException) { null }
        val navEnabled = try { AppSettings.navigationEnabled(context).toString() } catch (_: RuntimeException) { "unknown" }
        val mediaName = media?.let { AppSettings.mediaProfileLabel(it) } ?: "unknown"
        val navName = when (nav) {
            AppSettings.NAV_SOURCE_DIRECT -> if (AppSettings.ynkProfile(context)) "YNK" else "mVite"
            AppSettings.NAV_SOURCE_YANDEX -> "Yandex"
            AppSettings.NAV_SOURCE_2GIS -> "2GIS"
            else -> "unknown"
        }
        add("settings media=$mediaName nav=$navName nav_enabled=$navEnabled")
        val listener = try {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager?.isNotificationListenerAccessGranted(ComponentName(context, MediaNotificationListener::class.java))
        } catch (_: RuntimeException) { null }
        add("android notification_listener_access=${listener?.toString() ?: "unknown"}")
        for (pkg in packages(media, nav)) {
            val state = try {
                @Suppress("DEPRECATION")
                val info = context.packageManager.getPackageInfo(pkg, 0)
                "visible version=${label(info.versionName, 42)} code=${info.longVersionCode}"
            } catch (_: PackageManager.NameNotFoundException) {
                "not_visible"
            } catch (_: SecurityException) {
                "access_denied"
            } catch (_: RuntimeException) {
                "unavailable"
            }
            add("package $pkg $state")
        }
    }
}
