package kia.app.update.mvite

import android.content.pm.PackageManager
import kia.app.update.NavigatorPackage

internal enum class MviteNavigatorInstallation {
    MISSING, VERIFIED, OTHER, UNKNOWN;

    companion object {
        @Suppress("DEPRECATION")
        fun read(pm: PackageManager): MviteNavigatorInstallation = try {
            val info = pm.getPackageInfo(
                MviteNavigatorCatalog.NAV_PACKAGE,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
            fromSigner(NavigatorPackage.signer(info))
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
