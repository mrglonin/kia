package kia.app.update

import android.content.Context
import kia.app.update.mvite.MviteNavigatorCatalog

internal object UpdateVersionLabels {
    private val shippedBridge = setOf(
        "4933982fff578e64fe7b2d31a67dd0346afa167a27004fcc70e9c0f7646c72b8",
        "f505da7018695e4c79f9c67b8701182636f1a6fa20654b52b039b461e7423e1e"
    )

    // The package is shared with other navigators, so match only known Kia Core Bridge builds.
    fun readBridge(context: Context, bridgeRelease: String, remoteFingerprint: String): String {
        val info = InstalledApkInfo.read(context, MviteNavigatorCatalog.NAV_PACKAGE)
        val isBridge = info.sourceSha256 in shippedBridge ||
            (info.sourceSha256.isNotEmpty() && remoteFingerprint.split(';').any { entry ->
                val parts = entry.split(':')
                parts.size == 3 && parts[0].endsWith(".apk", true) && parts[1].equals(info.sourceSha256, true)
            })
        val bridgeVersion = bridgeRelease.ifBlank { "7.10" }
        return if (isBridge) "Установлен ${info.versionName}" else "Не установлен · выпуск $bridgeVersion"
    }
}
