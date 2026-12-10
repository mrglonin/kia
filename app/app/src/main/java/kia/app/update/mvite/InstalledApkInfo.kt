package kia.app.update.mvite

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import java.security.MessageDigest

internal data class InstalledApkInfo(val installed: Boolean, val versionName: String, val sourceSha256: String) {
    companion object {
        /** Hash using the same bounded cache as the main app. Call from a worker thread. */
        fun read(context: Context, packageName: String): InstalledApkInfo {
            val info = kia.app.update.InstalledApkInfo.read(context, packageName)
            return InstalledApkInfo(info.installed, info.versionName, info.sourceSha256)
        }
    }
}

internal enum class MviteNavigatorInstallation {
    MISSING, VERIFIED, OTHER, UNKNOWN;

    companion object {
        @Suppress("DEPRECATION")
        fun read(pm: PackageManager): MviteNavigatorInstallation = try {
            val info = pm.getPackageInfo(
                MviteNavigatorCatalog.NAV_PACKAGE,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
            fromSigner(currentNavigatorSigner(info))
        } catch (_: PackageManager.NameNotFoundException) {
            MISSING
        } catch (_: Exception) {
            UNKNOWN
        }

        internal fun fromSigner(sha256: String?): MviteNavigatorInstallation = when (sha256) {
            MviteNavigatorCatalog.TRUSTED_SIGNER -> VERIFIED
            null -> UNKNOWN
            else -> OTHER
        }
    }
}

internal fun currentNavigatorSigner(info: PackageInfo): String? {
    val cert = info.signingInfo?.apkContentsSigners?.singleOrNull()?.toByteArray() ?: return null
    return MviteNavigatorDownload.hex(MessageDigest.getInstance("SHA-256").digest(cert))
}
