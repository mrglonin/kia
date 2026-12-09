package kia.app.update.mvite

import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

internal class MviteNavigatorDownload(
    private val alive: () -> Boolean,
    private val progress: (Long, Long) -> Unit,
) {
    @Volatile private var connection: HttpsURLConnection? = null
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        connection?.disconnect()
    }

    fun check() {
        if (cancelled || !alive()) throw CancellationException()
    }

    private fun api(suffix: String, path: String): Uri.Builder =
        Uri.parse("https://cloud-api.yandex.net/v1/disk/public/resources$suffix").buildUpon()
            .appendQueryParameter("public_key", MviteNavigatorCatalog.DISK)
            .appendQueryParameter("path", path)

    private fun <T> read(url: URL, block: (InputStream, Long) -> T): T {
        var address = url
        repeat(6) {
            check()
            require(MviteNavigatorCatalog.allowedUrl(address)) { "Каталог вернул недопустимый адрес загрузки." }
            val c = address.openConnection() as HttpsURLConnection
            connection = c
            try {
                check()
                c.instanceFollowRedirects = false
                c.connectTimeout = 15_000
                c.readTimeout = 25_000
                c.setRequestProperty("Accept-Encoding", "identity")
                when (val code = c.responseCode) {
                    200 -> return c.inputStream.use { block(it, c.contentLengthLong) }
                    301, 302, 303, 307, 308 -> address = URL(address, c.getHeaderField("Location")
                        ?: throw IOException("Не получен адрес загрузки."))
                    else -> throw IOException("Яндекс Диск вернул HTTP $code.")
                }
            } finally {
                c.disconnect()
                connection = null
            }
        }
        throw IOException("Слишком много перенаправлений Яндекс Диска.")
    }

    private fun json(uri: Uri.Builder): JSONObject = read(URL(uri.build().toString())) { input, _ ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            check()
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > 1024 * 1024) throw IOException("Ответ каталога слишком большой.")
            out.write(buffer, 0, n)
        }
        JSONObject(out.toString("UTF-8"))
    }

    fun catalog(): List<MviteNavigatorCatalog.Entry> {
        val entries = mutableListOf<MviteNavigatorCatalog.Entry>()
        var offset = 0
        while (true) {
            val data = json(api("", MviteNavigatorCatalog.FOLDER)
                .appendQueryParameter("limit", "100").appendQueryParameter("offset", offset.toString())
                .appendQueryParameter("fields", "_embedded.total,_embedded.items.name,_embedded.items.type,_embedded.items.size,_embedded.items.sha256,_embedded.items.path"))
                .getJSONObject("_embedded")
            val items = data.getJSONArray("items")
            for (i in 0 until items.length()) {
                items.optJSONObject(i)?.let(MviteNavigatorCatalog::entry)?.let(entries::add)
            }
            offset += items.length()
            if (offset >= data.getInt("total")) break
            if (items.length() == 0 || offset >= 10000) throw IOException("Не удалось прочитать каталог целиком.")
        }
        return entries.distinctBy { it.sha }.sortedWith(compareByDescending<MviteNavigatorCatalog.Entry> { it.reference }.thenByDescending { it.name })
    }

    fun matches(file: File, size: Long, sha: String): Boolean {
        if (!file.isFile || file.length() != size) return false
        return file.inputStream().use { digestStream(it, null, size, { check() }) {} } == sha
    }

    fun download(entry: MviteNavigatorCatalog.Entry, temp: File) {
        val meta = json(api("/download", entry.path))
        require(meta.getString("method") == "GET" && !meta.optBoolean("templated")) { "Каталог не предоставил ссылку на APK." }
        val sha = read(URL(meta.getString("href"))) { input, length ->
            if (length >= 0 && length != entry.size) throw IOException("Размер APK в загрузке изменился. Откройте список снова.")
            temp.outputStream().use { out -> digestStream(input, out, entry.size, { check() }) { progress(it, entry.size) } }
        }
        if (sha != entry.sha) throw IOException("SHA-256 загрузки отличается от каталога. Установка отменена.")
    }

    companion object {
        fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

        internal fun digestStream(input: InputStream, output: OutputStream?, expectedSize: Long, check: () -> Unit, progress: (Long) -> Unit): String {
            val (count, sha) = copyAndHash(input, output, expectedSize, check, progress)
            if (count != expectedSize) throw IOException("Получен неполный APK. Повторите загрузку.")
            return sha
        }

        private fun copyAndHash(input: InputStream, output: OutputStream?, limit: Long,
                                check: () -> Unit, progress: (Long) -> Unit): Pair<Long, String> {
            val hash = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(128 * 1024)
            var count = 0L
            while (true) {
                check()
                val n = input.read(buf)
                if (n < 0) break
                count += n
                if (count > limit) throw IOException("Размер файла превышает допустимый.")
                hash.update(buf, 0, n)
                output?.write(buf, 0, n)
                progress(count)
            }
            return count to hex(hash.digest())
        }
    }
}
