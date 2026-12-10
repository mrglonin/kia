package kia.app.update.mvite

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import java.security.MessageDigest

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
