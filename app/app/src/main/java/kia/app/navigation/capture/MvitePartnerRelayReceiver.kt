package kia.app.navigation.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build

/** Accepts the service's explicit event and routes it through Kia's normal MVite licence gate. */
class MvitePartnerRelayReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION || intent.component != ComponentName(context, javaClass)) return
        val pm = context.packageManager
        if (!isServiceReady(pm) || !hasDeclaredRelay(pm)) return
        if (Build.VERSION.SDK_INT >= 34) {
            if (sentFromPackage != SERVICE_PACKAGE) return
            try {
                if (sentFromUid != pm.getPackageUid(SERVICE_PACKAGE, 0)) return
            } catch (_: PackageManager.NameNotFoundException) {
                return
            }
        }
        NavBroadcastReceiver.receiveMviteEnvelope(context, intent)
    }

    companion object {
        private const val ACTION = "kia.app.action.MVITE_SERVICE_EVENT"
        const val SERVICE_PACKAGE = "kia.app.mvite.service"
        const val SERVICE_CERT_SHA256 = "72631978082200032bd33700f86195786e63a5ddb43166d186baa934c0942ca7"
        const val SERVICE_METADATA = "kia.app.integration.MVITE_SERVICE_VERSION"
        const val SERVICE_PERMISSION = "kia.app.permission.RELAY_MVITE_TO_KIA"
        const val PARTNER_PACKAGE = "com.sorento.navi"
        const val VERSION_METADATA = "kia.app.integration.MVITE_RELAY_VERSION"
        const val PERMISSION = "com.sorento.navi.permission.SEND_MVITE_RELAY"
        const val CERT_SHA256 =
            "6c13e4b9cd1a857092d876a14b30d614a62e0e73ed51cc3d75afe8f3014233e5"
        private fun certificateBytes(digest: String) =
            ByteArray(32) { i -> digest.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        private val signer = certificateBytes(CERT_SHA256)
        private val serviceSigner = certificateBytes(SERVICE_CERT_SHA256)

        @JvmStatic
        fun isTrustedPartner(pm: PackageManager): Boolean =
            pm.hasSigningCertificate(PARTNER_PACKAGE, signer, PackageManager.CERT_INPUT_SHA256)

        /** Declared integration capability. Actual delivery additionally needs the publisher's call. */
        @JvmStatic
        fun hasDeclaredRelay(pm: PackageManager): Boolean {
            if (!isTrustedPartner(pm)) return false
            return declaresIntegration(pm, PARTNER_PACKAGE, VERSION_METADATA, PERMISSION, PARTNER_PACKAGE)
        }

        @JvmStatic
        fun isServiceReady(pm: PackageManager): Boolean {
            if (!pm.hasSigningCertificate(SERVICE_PACKAGE, serviceSigner, PackageManager.CERT_INPUT_SHA256)) return false
            if (!declaresIntegration(pm, SERVICE_PACKAGE, SERVICE_METADATA, SERVICE_PERMISSION, "kia.app")) return false
            return try {
                val component = ComponentName(SERVICE_PACKAGE, "$SERVICE_PACKAGE.PartnerEventReceiver")
                val receiver = pm.getReceiverInfo(component, 0)
                receiver.exported && receiver.enabled && receiver.permission == PERMISSION
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }

        @JvmStatic
        fun isServiceStopped(pm: PackageManager): Boolean = try {
            pm.getApplicationInfo(SERVICE_PACKAGE, 0).flags and ApplicationInfo.FLAG_STOPPED != 0
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }

        private fun declaresIntegration(
            pm: PackageManager, packageName: String, marker: String, required: String, owner: String,
        ): Boolean = try {
            val permission = pm.getPermissionInfo(required, 0)
            val app = pm.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
            permission.packageName == owner &&
                permission.protection == PermissionInfo.PROTECTION_SIGNATURE &&
                permission.protectionFlags == 0 &&
                pm.checkPermission(required, packageName) == PackageManager.PERMISSION_GRANTED &&
                app.enabled && (app.metaData?.getInt(marker, 0) ?: 0) >= 1
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}
