package kia.app.update.mvite

import kia.app.ui.KiaDialog

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.Settings
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.zip.ZipFile

@Suppress("DEPRECATION")
object MviteNavigatorInstaller {
    private const val PERMISSION = 50
    private const val INSTALL = 51
    private const val NAV_PACKAGE = MviteNavigatorCatalog.NAV_PACKAGE
    private const val MIME = "application/vnd.android.package-archive"
    private val worker = Executors.newSingleThreadExecutor()

    // Accessed on the main thread. Drop the window and its network request on Activity destruction.
    private data class Window(val dialog: Dialog, val cancel: () -> Unit, val busy: Boolean)
    private val windows = java.util.WeakHashMap<Activity, Window>()

    private fun showWindow(a: Activity, dialog: Dialog, busy: Boolean = false, cancel: () -> Unit = {}) {
        windows[a]?.let { old -> old.cancel(); old.dialog.dismiss() }
        val active = Window(dialog, cancel, busy)
        windows[a] = active
        dialog.setOnDismissListener { if (windows[a] === active) windows.remove(a) }
        dialog.show()
    }

    @JvmStatic fun onDestroy(a: Activity) {
        windows.remove(a)?.let { it.cancel(); it.dialog.dismiss() }
    }

    private fun alive(a: Activity) = !a.isFinishing && !a.isDestroyed
    private fun prefs(a: Activity) = a.getSharedPreferences("mvite-navigator-install", Context.MODE_PRIVATE)
    private fun dir(a: Activity) = File(a.cacheDir, kia.app.update.UpdateApkProvider.MVITE_DIR)
    private fun apk(a: Activity, sha: String) = File(dir(a), MviteNavigatorCatalog.verifiedName(sha))
    private fun mib(bytes: Long) = String.format(Locale.getDefault(), "%.1f МБ", bytes / 1048576.0)
    private fun message(a: Activity, text: String) {
        if (!alive(a)) return
        val dialog = KiaDialog(a, "Навигатор mVite")
        dialog.note(text, 0)
        dialog.action("Готово", false) { dialog.dismiss() }
        showWindow(a, dialog)
    }

    private fun <T> runTask(a: Activity, title: String, transfer: Boolean = false,
                            work: (MviteNavigatorDownload) -> T, done: (T) -> Unit) {
        if (!alive(a)) return
        if (windows[a]?.busy == true) return
        val dialog = KiaDialog(a, title)
        val detail = dialog.note(if (transfer) "Проверяем загрузку…" else "Подождите…", 0)
        val bar = dialog.progressBar()
        dialog.setCanceledOnTouchOutside(false)
        var lastUpdate = 0L
        val job = MviteNavigatorDownload({ alive(a) }) { bytes, size ->
            val now = SystemClock.elapsedRealtime()
            if (now - lastUpdate >= 200 || bytes == size) {
                lastUpdate = now
                a.runOnUiThread {
                    if (alive(a) && dialog.isShowing) {
                        bar.isIndeterminate = false
                        detail.text = "${mib(bytes)} из ${mib(size)}"
                        bar.progress = (bytes * 100L / size).toInt()
                    }
                }
            }
        }
        dialog.action("Отмена", false) { dialog.cancel() }
        dialog.setOnCancelListener { job.cancel() }
        showWindow(a, dialog, true, job::cancel)
        worker.execute {
            val result = runCatching { job.check(); work(job).also { job.check() } }
            a.runOnUiThread {
                if (!alive(a) || !dialog.isShowing || windows[a]?.dialog !== dialog) return@runOnUiThread
                windows.remove(a)
                dialog.dismiss()
                result.onSuccess(done).onFailure {
                    if (it !is CancellationException) {
                        // Network errors may contain a signed download URL. Keep them out of the dialog and logs.
                        val reason = it.message?.takeIf { s -> s.isNotBlank() && s.none { c -> c == '/' || c == '?' } && s.any { c -> c in 'А'..'я' } }
                            ?: "Проверьте подключение и свободное место, затем повторите попытку."
                        message(a, reason)
                    }
                }
            }
        }
    }

    @JvmStatic
    fun show(a: Activity) {
        runTask(a, "Каталог mVite", work = { job ->
            val result = runCatching { job.catalog() }
            job.check()
            if (result.isFailure && !hasDownload(a)) throw result.exceptionOrNull()!!
            result.getOrNull() to InstalledApkInfo.read(a, NAV_PACKAGE)
        }) { (entries, installed) ->
            val dialog = KiaDialog(a, "Каталог mVite")
            val same = entries?.firstOrNull { installed.installed && installed.sourceSha256.equals(it.sha, true) }
            if (same != null) a.getSharedPreferences("navigator-build", Context.MODE_PRIVATE).edit()
                .putString("sha", same.sha).putString("name", same.name).apply()
            dialog.note("Сборки Kia Navi на Яндекс Диске", 0)
            if (entries == null) {
                dialog.note("Нет связи с каталогом. Ранее скачанная сборка доступна на устройстве.")
                dialog.action("Установить скачанную сборку") { dialog.dismiss(); openDownload(a) }
            } else {
                if (entries.isEmpty()) dialog.note("В каталоге пока нет доступных сборок.")
                for (entry in entries) {
                    val supported = entry.abi == null || entry.abi in Build.SUPPORTED_ABIS
                    val title = if (entry.reference) "Яндекс Навигатор 28.5.1 · mVite 1.4-i" else entry.name
                    val abi = entry.abi ?: "ABI проверим при загрузке"
                    val info = listOfNotNull(abi, mib(entry.size), if (entry == same) "Установлена" else null).joinToString("  ·  ")
                    val action = when {
                        !supported -> "Не подходит для этого устройства"
                        entry == same -> "Загрузить повторно"
                        else -> "Скачать"
                    }
                    dialog.version(title, info, action, supported) { dialog.dismiss(); prepare(a, entry) }
                }
            }
            showWindow(a, dialog)
        }
    }

    private fun prepare(a: Activity, e: MviteNavigatorCatalog.Entry) {
        runTask(a, "Загрузка Навигатора", true, { j ->
            val folder = dir(a)
            if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Не удалось открыть папку загрузки.")
            // This executor serializes all navigator downloads, so abandoned partials can be safely reclaimed.
            folder.listFiles()?.filter { it.name.startsWith("download-") && it.name.endsWith(".partial.apk") }?.forEach { it.delete() }
            val target = apk(a, e.sha)
            val verifiedVersion = if (j.matches(target, e.size, e.sha)) verifyArchive(a, target)
            else {
                target.delete()
                val storage = a.getSystemService(StorageManager::class.java)
                val volume = storage.getUuidForPath(folder)
                try {
                    if (storage.getAllocatableBytes(volume) < e.size) throw IOException()
                    storage.allocateBytes(volume, e.size)
                } catch (_: IOException) {
                    throw IOException("Для загрузки требуется ${mib(e.size)} свободного места.")
                }
                val tmp = File.createTempFile("download-", ".partial.apk", folder)
                try {
                    j.download(e, tmp)
                    val version = verifyArchive(a, tmp)
                    j.check()
                    if (!tmp.renameTo(target)) throw IOException("Не удалось сохранить проверенный APK.")
                    // Keep a single verified navigator in this app's cache.
                    folder.listFiles()?.filter { it != target && MviteNavigatorCatalog.isVerifiedName(it.name) }?.forEach { it.delete() }
                    version
                } finally { tmp.delete() }
            }
            // Publish this metadata alongside the completed file even if the screen rotates now.
            a.getSharedPreferences("navigator-downloaded", Context.MODE_PRIVATE).edit()
                .putString("sha", e.sha).putLong("size", e.size).putString("name", e.name)
                .putBoolean("catalog", true).apply()
            a.getSharedPreferences("navigator-build", Context.MODE_PRIVATE).edit()
                .putString("sha", e.sha).putString("name", e.name).apply()
            verifiedVersion
        }) { version ->
            installPrompt(a, e.sha, e.size, version)
        }
    }

    @JvmStatic
    private fun hasDownload(a: Activity): Boolean {
        val saved = a.getSharedPreferences("navigator-downloaded", Context.MODE_PRIVATE)
        val sha = saved.getString("sha", null) ?: return false
        val size = saved.getLong("size", -1)
        return validCloudFile(a, sha, size) && apk(a, sha).isFile
    }

    private fun validCloudFile(a: Activity, sha: String, size: Long): Boolean {
        val saved = a.getSharedPreferences("navigator-downloaded", Context.MODE_PRIVATE)
        return MviteNavigatorCatalog.canResume(saved.getBoolean("catalog", false), saved.getString("sha", null),
            saved.getLong("size", -1), sha, size)
    }

    @JvmStatic
    private fun openDownload(a: Activity) {
        if (!hasDownload(a)) {
            message(a, "Сохранённый APK недоступен. Выберите сборку в каталоге.")
            return
        }
        val saved = a.getSharedPreferences("navigator-downloaded", Context.MODE_PRIVATE)
        val sha = saved.getString("sha", null) ?: return
        val size = saved.getLong("size", -1L)
        if (!sha.matches(Regex("[0-9a-f]{64}")) || size !in 1..MviteNavigatorCatalog.MAX_SIZE) return
        runTask(a, "Проверяем скачанный APK", work = { job ->
            val file = apk(a, sha)
            if (!job.matches(file, size, sha)) throw IOException("Сохранённый APK изменён или удалён. Повторите загрузку.")
            verifyArchive(a, file)
        }) { version -> installPrompt(a, sha, size, version) }
    }

    private fun installPrompt(a: Activity, sha: String, size: Long, version: String) {
        val prompt = KiaDialog(a, "Готово к установке")
        prompt.card("Яндекс Навигатор").text = "Версия $version  ·  ${mib(size)}"
        prompt.note("Размер, SHA-256 и подпись проверены. Установку нужно подтвердить в Android.", 2)
        prompt.action("Установить") {
            prompt.dismiss()
            prefs(a).edit().putString("sha", sha).putLong("size", size).apply()
            if (a.packageManager.canRequestPackageInstalls()) verifyAndInstall(a, sha, size)
            else try {
                a.startActivityForResult(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}")), PERMISSION)
            } catch (_: Exception) {
                prefs(a).edit().clear().apply()
                message(a, "Не удалось открыть разрешение на установку приложений из Kia.")
            }
        }
        showWindow(a, prompt)
    }

    private fun verifyAndInstall(a: Activity, sha: String, size: Long) {
        runTask(a, "Проверяем сохранённый APK", work = { j ->
            if (!validCloudFile(a, sha, size)) throw IOException("Выберите сборку из облачного каталога.")
            val file = apk(a, sha)
            if (!j.matches(file, size, sha)) throw IOException("Проверенный файл недоступен. Выберите версию заново.")
            verifyArchive(a, file, true)
        }) { install(a, sha) }
    }

    private fun currentSigner(i: PackageInfo): String? {
        val cert = i.signingInfo?.apkContentsSigners?.singleOrNull()?.toByteArray() ?: return null
        return MviteNavigatorDownload.hex(MessageDigest.getInstance("SHA-256").digest(cert))
    }

    private fun verifyArchive(a: Activity, file: File, checkInstalled: Boolean = false): String {
        val pm = a.packageManager
        // Older Android package parsers collect archive certificates only when both flags are present.
        // The identity comparison still uses only the current, single APK signer.
        val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: throw IOException("Android не смог проверить APK.")
        MviteNavigatorCatalog.archiveIdentityError(archive.packageName, currentSigner(archive))?.let { throw IOException(it) }
        if ((archive.applicationInfo?.minSdkVersion ?: Int.MAX_VALUE) > Build.VERSION.SDK_INT) throw IOException("Этот APK требует более новой версии Android.")
        val abis = ZipFile(file).use { zip ->
            val lib = Regex("^lib/([^/]+)/[^/]+\\.so$")
            zip.entries().asSequence().mapNotNull { lib.matchEntire(it.name)?.groupValues?.get(1) }.toSet()
        }
        if (abis.isNotEmpty() && abis.none { it in Build.SUPPORTED_ABIS }) throw IOException("Архитектура библиотек APK не подходит этому устройству.")
        val installed = if (checkInstalled) try { pm.getPackageInfo(NAV_PACKAGE, flags) } catch (_: PackageManager.NameNotFoundException) { null } else null
        if (installed != null) {
            MviteNavigatorCatalog.compatibilityError(currentSigner(installed) == MviteNavigatorCatalog.TRUSTED_SIGNER, installed.longVersionCode, archive.longVersionCode)?.let { throw IOException(it) }
        }
        return archive.versionName ?: archive.longVersionCode.toString()
    }

    private fun install(a: Activity, sha: String) {
        val uri = Uri.Builder().scheme("content").authority("${a.packageName}.updateprovider")
            .appendPath(MviteNavigatorCatalog.verifiedName(sha)).build()
        try {
            a.startActivityForResult(Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                setDataAndType(uri, MIME)
                clipData = ClipData.newRawUri("APK", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_RETURN_RESULT, true)
            }, INSTALL)
        } catch (_: Exception) {
            prefs(a).edit().clear().apply()
            message(a, "Не удалось открыть установщик пакетов Android.")
        }
    }

    @JvmStatic
    fun onActivityResult(a: Activity, requestCode: Int, resultCode: Int): Boolean {
        if (requestCode != PERMISSION && requestCode != INSTALL) return false
        val store = prefs(a)
        val sha = store.getString("sha", null)
        val size = store.getLong("size", -1)
        if (sha == null || !Regex("[0-9a-f]{64}").matches(sha) || size !in 1..MviteNavigatorCatalog.MAX_SIZE) {
            store.edit().clear().apply()
            message(a, "Сведения о выбранном APK недоступны. Откройте список версий снова.")
            return true
        }
        if (requestCode == PERMISSION && a.packageManager.canRequestPackageInstalls()) {
            verifyAndInstall(a, sha, size)
        } else {
            store.edit().clear().apply()
            when {
                requestCode == PERMISSION -> message(a, "Разрешение на установку приложений из Kia не выдано. APK сохранён в кэше.")
                else -> runTask(a, "Проверяем установленную версию", work = { InstalledApkInfo.read(a, NAV_PACKAGE) }) { current ->
                    message(a, when {
                        current.installed && current.sourceSha256.equals(sha, true) -> "Навигатор ${current.versionName} установлен. SHA-256 совпадает с выбранным APK."
                        resultCode == Activity.RESULT_CANCELED -> "Установка отменена или отклонена Android. Выбранная сборка не установлена."
                        else -> "Android вернул управление. Установку выбранного APK по SHA-256 подтвердить не удалось."
                    })
                }
            }
        }
        return true
    }
}
