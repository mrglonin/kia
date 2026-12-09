package kia.app.update

import android.content.Context
import kia.app.update.mvite.MviteNavigatorCatalog
import kia.app.update.mvite.NavigatorPanel

internal object UpdateVersionLabels {
    private val shippedBridge = setOf(
        "4933982fff578e64fe7b2d31a67dd0346afa167a27004fcc70e9c0f7646c72b8",
        "f505da7018695e4c79f9c67b8701182636f1a6fa20654b52b039b461e7423e1e"
    )

    // Both navigator variants share a package ID. Identify the installed variant before assigning a version.
    fun read(context: Context, bridgeRelease: String, remoteFingerprint: String): Pair<String, String> {
        val info = InstalledApkInfo.read(context, MviteNavigatorCatalog.NAV_PACKAGE)
        val saved = context.getSharedPreferences("navigator-build", Context.MODE_PRIVATE)
        val name = saved.getString("name", null)?.takeIf { info.sourceSha256.isNotEmpty() && info.sourceSha256 == saved.getString("sha", "") }
        val isMvite = info.sourceSha256 == MviteNavigatorCatalog.REFERENCE_SHA || name != null ||
            (info.installed && runCatching { context.packageManager.hasSigningCertificate(
                MviteNavigatorCatalog.NAV_PACKAGE, MviteNavigatorCatalog.TRUSTED_SIGNER.chunked(2).map { it.toInt(16).toByte() }.toByteArray(),
                android.content.pm.PackageManager.CERT_INPUT_SHA256) }.getOrDefault(false))
        val isBridge = !isMvite && (info.sourceSha256 in shippedBridge ||
            (info.sourceSha256.isNotEmpty() && remoteFingerprint.split(';').any { entry ->
                val parts = entry.split(':')
                parts.size == 3 && parts[0].endsWith(".apk", true) && parts[1].equals(info.sourceSha256, true)
            }))
        val bridgeVersion = bridgeRelease.ifBlank { "7.10" }
        val bridge = if (isBridge) "Установлен " + info.versionName else "Не установлен · выпуск $bridgeVersion"
        val mvite = if (isMvite) "Установлен " + NavigatorPanel.installationLabel(
            kia.app.update.mvite.InstalledApkInfo(info.installed, info.versionName, info.sourceSha256), name
        ) else "Не установлен · проверенная 1.4-i"
        return bridge to mvite
    }
}
