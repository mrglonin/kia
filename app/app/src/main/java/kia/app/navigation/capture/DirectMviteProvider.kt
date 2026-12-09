package kia.app.navigation.capture

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder

/** Supported since Android 10. There is no read or grant-URI interface. */
class DirectMviteProvider : ContentProvider() {
    private val events = Uri.parse("content://kia.app.mvite.input/events")
    override fun onCreate() = true
    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        val ctx = requireNotNull(context)
        if (!MviteSenderPolicy.sender(ctx.packageManager, Binder.getCallingUid(), callingPackage))
            throw SecurityException("mVite navigator required")
        require(uri == events)
        val token = Binder.clearCallingIdentity()
        return try {
            if (DirectMviteIngress.accept(ctx) {
                if (values?.size() == 1) values["payload"] else null
            }) events else null
        } finally { Binder.restoreCallingIdentity(token) }
    }
    override fun getType(uri: Uri): String? = null
    override fun bulkInsert(uri: Uri, values: Array<out ContentValues>): Int = throw UnsupportedOperationException()
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
}
