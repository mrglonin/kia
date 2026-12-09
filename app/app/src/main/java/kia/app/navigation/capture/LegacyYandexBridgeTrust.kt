package kia.app.navigation.capture

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import java.io.File
import java.util.concurrent.Executors
import kia.app.update.FileSha256Cache

/** Confines historical Yandex 7.10 compatibility to this input. Its old signer was public. */
internal object LegacyYandexBridgeTrust {
    const val PACKAGE = "ru.yandex.yandexnavi"
    const val PERMISSION = "com.yandex.permission.READ_CREDENTIALS_STR"
    private val known = setOf(
        "4933982fff578e64fe7b2d31a67dd0346afa167a27004fcc70e9c0f7646c72b8",
        "f505da7018695e4c79f9c67b8701182636f1a6fa20654b52b039b461e7423e1e",
    )
    private val exec = Executors.newSingleThreadExecutor()
    private val cache = FileSha256Cache()
    private data class Entry(val key: String, val verdict: Boolean?)
    @Volatile private var state: Entry? = null

    fun accepts(hash: String, holder: String?, level: Int, flags: Int, granted: Boolean, uid: Int, expected: Int): Boolean =
        hash in known && holder == PACKAGE && level == PermissionInfo.PROTECTION_SIGNATURE &&
            flags == 0 && granted && (uid < 0 || uid == expected)

    fun permitted(context: Context, uid: Int): Boolean {
        val pm = context.packageManager
        try {
            val app = pm.getApplicationInfo(PACKAGE, 0)
            val perm = pm.getPermissionInfo(PERMISSION, 0)
            if (perm.packageName != PACKAGE || perm.protection != PermissionInfo.PROTECTION_SIGNATURE ||
                perm.protectionFlags != 0 || (uid >= 0 && uid != app.uid) ||
                pm.checkPermission(PERMISSION, PACKAGE) != PackageManager.PERMISSION_GRANTED) return false
            val file = File(app.sourceDir)
            val key = file.path + "/" + file.length() + "/" + file.lastModified()
            synchronized(this) {
                val previous = state
                if (previous?.key == key) return previous.verdict == true
                // Do not hash a 115 MB APK on the main or USB thread. A subsequent update is
                // accepted once the installed immutable base has been validated.
                state = Entry(key, null)
                exec.execute {
                    val result = accepts(cache.sha256(file), perm.packageName, perm.protection,
                        perm.protectionFlags, true, uid, app.uid)
                    synchronized(this) { if (state?.key == key) state = Entry(key, result) }
                }
            }
        } catch (_: PackageManager.NameNotFoundException) { } catch (_: SecurityException) { }
        return false
    }
}
