package kia.app.update

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Binder
import com.hoho.android.usbserial.driver.UsbSerialProber
import kia.app.navigation.capture.MvitePartnerRelayReceiver
import kia.app.protocol.adapter.AdapterGateway

/** One read-only MCU snapshot. No routes, writes, persistent adapter identifiers, or USB claims. */
class MviteAdapterProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val ctx = requireNotNull(context)
        val pm = ctx.packageManager
        val partner = MvitePartnerRelayReceiver.PARTNER_PACKAGE
        val uid = Binder.getCallingUid()
        val trusted =
            try {
                callingPackage == partner &&
                    pm.getPackageUid(partner, 0) == uid &&
                    MvitePartnerRelayReceiver.isTrustedPartner(pm)
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        if (!trusted) throw SecurityException("Kia Navi publisher required")
        require(
            uri == Uri.parse("content://kia.app.mvite.adapter/status") &&
                selection == null &&
                selectionArgs == null &&
                sortOrder == null
        )
        val columns = projection?.toList() ?: listOf("state", "uid")
        require(
            columns.isNotEmpty() &&
                columns.size <= 2 &&
                columns.all { it == "state" || it == "uid" }
        )
        val token = Binder.clearCallingIdentity()
        try {
            val attached: Boolean? =
                try {
                    ctx.getSystemService(UsbManager::class.java)?.deviceList?.values?.any {
                        UsbSerialProber.getDefaultProber().probeDevice(it) != null
                    }
                } catch (_: SecurityException) {
                    null
                }
            val reading = AdapterGateway.get(ctx).readMviteAdapter(attached)
            return MatrixCursor(columns.toTypedArray(), 1).apply {
                addRow(columns.map { if (it == "state") reading.state else reading.uid })
            }
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException()

    override fun bulkInsert(uri: Uri, values: Array<out ContentValues>): Int =
        throw UnsupportedOperationException()

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException()

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
}
