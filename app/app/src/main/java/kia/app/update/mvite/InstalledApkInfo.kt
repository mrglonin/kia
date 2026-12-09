package kia.app.update.mvite

import android.content.Context

internal data class InstalledApkInfo(val installed: Boolean, val versionName: String, val sourceSha256: String) {
    companion object {
        /** Hash using the same bounded cache as the main app. Call from a worker thread. */
        fun read(context: Context, packageName: String): InstalledApkInfo {
            val info = kia.app.update.InstalledApkInfo.read(context, packageName)
            return InstalledApkInfo(info.installed, info.versionName, info.sourceSha256)
        }
    }
}
