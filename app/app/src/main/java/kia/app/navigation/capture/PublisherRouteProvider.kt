package kia.app.navigation.capture

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicInteger
import kia.app.protocol.adapter.AdapterGateway

/** Only the signed publisher service can write. Route contents cannot be read through IPC. */
class PublisherRouteProvider : ContentProvider() {
    private val address = Uri.parse("content://kia.app.mvite.route/events")
    private val main = Handler(Looper.getMainLooper())
    private val queued = AtomicInteger(0)

    override fun onCreate() = true

    private fun checkPublisher(ctx: Context) {
        val pm = ctx.packageManager
        val pkg = MvitePartnerRelayReceiver.PARTNER_PACKAGE
        val uid = Binder.getCallingUid()
        val ok = try {
            callingPackage == pkg && pm.getPackageUid(pkg, 0) == uid &&
                pm.getPackagesForUid(uid)?.toList() == listOf(pkg) &&
                MvitePartnerRelayReceiver.isTrustedPartner(pm) &&
                (pm.getApplicationInfo(pkg, PackageManager.GET_META_DATA).metaData
                    ?.getInt(MvitePartnerRelayReceiver.SERVICE_METADATA, 0) ?: 0) >= 2
        } catch (_: PackageManager.NameNotFoundException) { false }
        if (!ok) throw SecurityException("Publisher service required")
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri {
        val ctx = requireNotNull(context)
        checkPublisher(ctx)
        require(uri == address && values != null && values.size() == 2)
        val raw = values["payload"] as? String
        val provenance = values["source_verified"] as? Int
        require(raw != null && raw.isNotEmpty() && raw.length <= 65_536 && (provenance == 0 || provenance == 1))
        val verified = provenance == 1
        val token = Binder.clearCallingIdentity()
        try {
            val gateway = AdapterGateway.get(ctx)
            if (gateway.readMviteAdapter(null).state != "licensed") throw SecurityException("No current adapter license")
            PublisherRouteInbox.receive(raw, verified)
            if (verified) {
                // Never upgrade a queued packet across a USB reconnection or license change.
                val grant = gateway.mviteSubscriptionGrant()
                val stamp = SystemClock.elapsedRealtime()
                if (queued.incrementAndGet() <= 32) {
                    val posted = main.post {
                        try {
                            if (SystemClock.elapsedRealtime() - stamp <= 2500L &&
                                gateway.mviteSubscriptionGrant() === grant) {
                                NavBroadcastReceiver.receiveMviteEnvelope(ctx, Intent(MviteNavigationMessage.ACTION).putExtra("payload", raw))
                            }
                        } finally { queued.decrementAndGet() }
                    }
                    if (!posted) queued.decrementAndGet()
                } else { queued.decrementAndGet() }
            }
        } finally { Binder.restoreCallingIdentity(token) }
        return address
    }
    override fun getType(uri: Uri): String? = null
    override fun bulkInsert(uri: Uri, values: Array<out ContentValues>): Int = throw UnsupportedOperationException()
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
}
