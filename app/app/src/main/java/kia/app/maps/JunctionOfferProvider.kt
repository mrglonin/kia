package kia.app.maps

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

/** YNK can ask about one coarse cell. No network request, stored location or download. */
class JunctionOfferProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != "offer" || callingPackage != "ru.yandex.yandexnavi" || extras == null) return null
        val ctx = context ?: return null
        val region = MapCoverage.lookup(ctx, extras.getDouble("y", Double.NaN), extras.getDouble("x", Double.NaN))
            ?: return null
        val edition = MapEdition.localCatalog(ctx)[region] ?: return null
        return Bundle().apply {
            putString("region", region.id)
            putString("name", region.name)
            putLong("size", edition.bytes)
            putBoolean("installed", JunctionDownloads.store(ctx).file(region).isFile)
        }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException()
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
}
