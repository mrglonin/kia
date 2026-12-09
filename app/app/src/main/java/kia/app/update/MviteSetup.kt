package kia.app.update

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.hoho.android.usbserial.driver.UsbSerialProber
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import kia.app.navigation.capture.MvitePartnerRelayReceiver as Relay
import kia.app.protocol.adapter.AdapterGateway
import org.json.JSONObject

internal object MviteSetup {
    const val INSTALL_PERMISSION = 48
    const val INSTALL_SERVICE = 49
    private const val APK = "application/vnd.android.package-archive"
    private val io = Executors.newSingleThreadExecutor()
    private const val FLAGS =
        PackageManager.GET_META_DATA or PackageManager.GET_SIGNING_CERTIFICATES

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private fun author(info: PackageInfo): Boolean {
        val certificates = info.signingInfo?.apkContentsSigners ?: return false
        return certificates.size == 1 &&
            hex(MessageDigest.getInstance("SHA-256").digest(certificates.single().toByteArray())) ==
                Relay.CERT_SHA256
    }

    private fun kind(i: PackageInfo?) =
        PublisherServiceIdentity.kind(
            i != null,
            i != null && author(i),
            i?.applicationInfo?.metaData?.getInt(Relay.SERVICE_METADATA, 0) ?: 0,
            i?.longVersionCode ?: 0L,
        )

    private fun installed(a: Activity): PackageInfo? =
        try {
            a.packageManager.getPackageInfo(Relay.PARTNER_PACKAGE, FLAGS)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }

    private fun mayInstall(a: Activity): Boolean =
        kind(installed(a)) in setOf(PublisherInstall.SERVICE, PublisherInstall.ABSENT)

    fun show(a: Activity) {
        val pad = (20 * a.resources.displayMetrics.density).toInt()
        val content =
            LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad / 2, pad, pad / 2)
            }
        fun label() =
            TextView(a).apply {
                textSize = 16f
                setPadding(0, pad / 3, 0, pad / 3)
                content.addView(this)
            }
        val license = label()
        val reception = label().apply { visibility = android.view.View.GONE }
        val status = label()
        val buttons =
            LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                content.addView(this)
            }
        val dialog =
            AlertDialog.Builder(a)
                .setTitle("Сервис mVite для Kia")
                .setView(ScrollView(a).apply { addView(content) })
                .setPositiveButton("Готово", null)
                .create()
        val handler = Handler(Looper.getMainLooper())
        val updateLicense =
            object : Runnable {
                override fun run() {
                    if (!dialog.isShowing) return
                    val gateway = AdapterGateway.get(a)
                    val attached =
                        gateway.usbReady() ||
                            try {
                                a.getSystemService(UsbManager::class.java)
                                    ?.deviceList
                                    ?.values
                                    ?.any {
                                        UsbSerialProber.getDefaultProber().probeDevice(it) != null
                                    } == true
                            } catch (_: SecurityException) {
                                true
                            }
                    val r = gateway.mviteSubscriptionStatus()
                    val text =
                        when {
                            !attached -> "Без адаптера. Проверка лицензии при подключении."
                            r == true -> "Лицензия mVite подтверждена адаптером."
                            r == false -> "На адаптере нет лицензии mVite."
                            else -> "Лицензия mVite пока не подтверждена."
                        }
                    if (!text.contentEquals(license.text)) license.text = text
                    val seen = kia.app.navigation.capture.PublisherRouteInbox.statusLine()
                    reception.visibility =
                        if (seen == null) android.view.View.GONE else android.view.View.VISIBLE
                    if (seen != null && !seen.contentEquals(reception.text)) reception.text = seen
                    handler.postDelayed(this, 1500L)
                }
            }
        fun button(name: String, action: () -> Unit) {
            buttons.addView(
                Button(a).apply {
                    text = name
                    isAllCaps = false
                    setOnClickListener {
                        dialog.dismiss()
                        action()
                    }
                }
            )
        }
        fun render(r: MviteServiceRelease?, catalog: String) {
            if (!dialog.isShowing) return
            buttons.removeAllViews()
            val i = installed(a)
            val k = kind(i)
            val note =
                when (k) {
                    PublisherInstall.ORIGINAL ->
                        "Установлен оригинальный Kia Navi ${i?.versionName}. Он занимает тот же Android ID. Kia сохранит приложение и его данные."
                    PublisherInstall.OTHER ->
                        "Этот Android ID занят другой сборкой. Управление установкой и удалением недоступно."
                    PublisherInstall.ABSENT -> "Сервис не установлен."
                    PublisherInstall.SERVICE -> "Сервис установлен · ${i?.versionName}."
                }
            status.text = listOf(catalog, note).filter { it.isNotBlank() }.joinToString("\n")
            if (k == PublisherInstall.SERVICE) {
                button("Открыть сервис") {
                    if (kind(installed(a)) == PublisherInstall.SERVICE)
                        runCatching {
                                a.startActivity(
                                    Intent()
                                        .setComponent(
                                            ComponentName(
                                                Relay.PARTNER_PACKAGE,
                                                "kia.app.mvite.service.ServiceStatusActivity",
                                            )
                                        )
                                )
                            }
                            .onFailure { info(a, "Не удалось открыть сервис.") }
                }
            }
            if (
                r != null &&
                    (k == PublisherInstall.ABSENT || k == PublisherInstall.SERVICE) &&
                    (i?.longVersionCode ?: 0) <= r.versionCode
            )
                button(
                    if (k == PublisherInstall.ABSENT) "Скачать и установить сервис"
                    else if (i!!.longVersionCode < r.versionCode) "Обновить до ${r.versionName}"
                    else "Переустановить сервис"
                ) {
                    download(a)
                }
            if (k == PublisherInstall.SERVICE) {
                button("Удалить сервис…") {
                    if (kind(installed(a)) == PublisherInstall.SERVICE)
                        runCatching {
                                a.startActivity(
                                    Intent(
                                        Intent.ACTION_DELETE,
                                        Uri.fromParts("package", Relay.PARTNER_PACKAGE, null),
                                    )
                                )
                            }
                            .onFailure { info(a, "Не удалось открыть системное удаление.") }
                }
            }
            if (catalog.isNotEmpty() && !catalog.startsWith("Проверяем"))
                button("Проверить выпуск") { show(a) }
        }
        dialog.setOnDismissListener { handler.removeCallbacks(updateLicense) }
        dialog.show()
        updateLicense.run()
        render(null, "Проверяем выпуск…")
        io.execute {
            val result = runCatching { catalog() }
            a.runOnUiThread {
                if (!a.isFinishing && !a.isDestroyed && dialog.isShowing) {
                    val r = result.getOrNull()
                    render(
                        r,
                        when {
                            result.isFailure ->
                                "Каталог недоступен. Установка из непроверенного источника отключена."
                            r == null -> "Подписанный сервис пока недоступен."
                            else -> "Опубликован выпуск ${r.versionName}."
                        },
                    )
                }
            }
        }
    }

    private fun catalog(): MviteServiceRelease? {
        val http = connect(MviteServiceRelease.CATALOG)
        try {
            if (http.responseCode == HttpURLConnection.HTTP_NOT_FOUND) return null
            check(http.responseCode == HttpURLConnection.HTTP_OK)
            val data =
                http.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val b = ByteArray(4096)
                    while (true) {
                        val n = input.read(b)
                        if (n < 0) break
                        require(out.size() + n <= 131072)
                        out.write(b, 0, n)
                    }
                    out.toString("UTF-8")
                }
            return MviteServiceRelease.parse(JSONObject(data))
        } finally {
            http.disconnect()
        }
    }

    private fun connect(url: String) =
        (URL(url).openConnection() as javax.net.ssl.HttpsURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 15000
        }

    private fun download(a: Activity) {
        if (!mayInstall(a)) {
            info(a, "Установка невозможна. Этот Android ID уже занят.")
            return
        }
        val progress =
            AlertDialog.Builder(a)
                .setMessage("Загрузка подписанного сервиса…")
                .setNegativeButton("Отмена", null)
                .show()
        val task =
            io.submit {
                val result = runCatching {
                    val r = requireNotNull(catalog()) { "Подписанный выпуск ещё не опубликован." }
                    val h = connect(r.url)
                    try {
                        require(h.responseCode == HttpURLConnection.HTTP_OK) {
                            "Файл выпуска недоступен."
                        }
                        h.inputStream.use { stage(a, it, r) } to r
                    } finally {
                        h.disconnect()
                    }
                }
                a.runOnUiThread {
                    if (a.isFinishing || a.isDestroyed || !progress.isShowing) return@runOnUiThread
                    progress.dismiss()
                    result
                        .onSuccess { (file, r) -> install(a, file, r.versionCode) }
                        .onFailure {
                            info(
                                a,
                                it.message?.take(200)
                                    ?: "Не удалось загрузить подтверждённый выпуск.",
                            )
                        }
                }
            }
        progress.setOnDismissListener { task.cancel(true) }
    }

    private fun stage(a: Activity, input: InputStream, r: MviteServiceRelease): File {
        val dir = File(a.cacheDir, UpdateApkProvider.MVITE_DIR)
        require(dir.isDirectory || dir.mkdirs())
        val tmp = File.createTempFile("publisher-", ".apk", dir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var count = 0L
            tmp.outputStream().buffered().use { out ->
                val buf = ByteArray(32768)
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
                    val n = input.read(buf)
                    if (n < 0) break
                    count += n
                    require(count <= r.size) { "Размер APK превышает размер выпуска." }
                    digest.update(buf, 0, n)
                    out.write(buf, 0, n)
                }
            }
            require(count == r.size && hex(digest.digest()) == r.sha256) {
                "Размер или SHA-256 файла не совпадает с каталогом."
            }
            val i = a.packageManager.getPackageArchiveInfo(tmp.path, FLAGS)
            require(
                i != null &&
                    i.packageName == Relay.PARTNER_PACKAGE &&
                    kind(i) == PublisherInstall.SERVICE &&
                    i.longVersionCode == r.versionCode &&
                    i.versionName == r.versionName
            ) {
                "Пакет, подпись, версия или маркер сервиса не совпадают с выпуском."
            }
            val file = File(dir, "mvite-partner-${r.sha256}.apk")
            check(tmp.renameTo(file))
            dir.listFiles()
                ?.filter {
                    it != file && it.name.matches(Regex("mvite-partner-[0-9a-f]{64}\\.apk"))
                }
                ?.forEach { it.delete() }
            return file
        } finally {
            tmp.delete()
        }
    }

    private fun install(a: Activity, file: File, code: Long) {
        if (!mayInstall(a) || (installed(a)?.longVersionCode ?: 0L) > code) {
            info(a, "Пакет занят или установлена более новая версия.")
            return
        }
        if (!a.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(a)
                .setMessage("Разрешите Kia устанавливать приложения в настройках Android.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Настройки") { _, _ ->
                    a.getPreferences(Activity.MODE_PRIVATE)
                        .edit()
                        .putString("mvite393Pending", file.name)
                        .putLong("mvite393Code", code)
                        .apply()
                    runCatching {
                            a.startActivityForResult(
                                Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:${a.packageName}"),
                                ),
                                INSTALL_PERMISSION,
                            )
                        }
                        .onFailure { info(a, "Не удалось открыть настройки.") }
                }
                .show()
            return
        }
        val uri =
            Uri.Builder()
                .scheme("content")
                .authority("${a.packageName}.updateprovider")
                .appendPath(file.name)
                .build()
        @Suppress("DEPRECATION")
        val intent =
            Intent(Intent.ACTION_INSTALL_PACKAGE)
                .setDataAndType(uri, APK)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(Intent.EXTRA_RETURN_RESULT, true)
        runCatching { a.startActivityForResult(intent, INSTALL_SERVICE) }
            .onFailure { info(a, "Системный установщик недоступен.") }
    }

    fun resumeInstall(a: Activity) {
        val prefs = a.getPreferences(Activity.MODE_PRIVATE)
        val name = prefs.getString("mvite393Pending", null) ?: return
        val code = prefs.getLong("mvite393Code", 0)
        prefs.edit().remove("mvite393Pending").remove("mvite393Code").apply()
        val file = File(File(a.cacheDir, UpdateApkProvider.MVITE_DIR), name)
        if (
            a.packageManager.canRequestPackageInstalls() &&
                name.matches(Regex("mvite-partner-[0-9a-f]{64}\\.apk")) &&
                file.isFile
        )
            install(a, file, code)
    }

    fun onInstalled(a: Activity, resultCode: Int) {
        if (resultCode == Activity.RESULT_OK && kind(installed(a)) == PublisherInstall.SERVICE)
            show(a)
    }

    private fun info(a: Activity, text: String) {
        AlertDialog.Builder(a)
            .setTitle("Сервис mVite")
            .setMessage(text)
            .setPositiveButton("Готово", null)
            .show()
    }
}
