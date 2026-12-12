package kia.app.update

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Загрузка большого файла на мобильном интернете: после обрыва продолжает с того же места. */
internal class ResumableDownload(
    private val open: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection },
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
) {
    /** [onProgress] получает число готовых байтов, [onWait] вызывается, когда связь пропала и будет повтор. */
    fun fetch(url: String, part: File, size: Long, onProgress: (Long) -> Unit, onWait: (Long) -> Unit) {
        if (part.length() > size) part.delete()
        var failures = 0
        while (part.length() < size) {
            val before = part.length()
            try {
                attempt(url, part, size, onProgress)
                if (part.length() < size) throw IOException("Connection closed early")
            } catch (e: IOException) {
                failures = if (part.length() > before) 1 else failures + 1
                if (failures >= MAX_FAILURES) throw e
                onWait(part.length())
                pause(RETRY_MS)
            }
        }
    }

    private fun attempt(url: String, part: File, size: Long, onProgress: (Long) -> Unit) {
        var done = part.length()
        val connection = open(url)
        try {
            connection.connectTimeout = 12_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("User-Agent", "KiaUpdater")
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (done > 0) connection.setRequestProperty("Range", "bytes=$done-")
            val code = connection.responseCode
            if (code == 416) part.delete() // просим место за концом файла: начнём заново
            if (code in 400..499 && code != 408 && code != 416 && code != 429) throw IllegalStateException("HTTP $code")
            if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) throw IOException("HTTP $code")
            val append = code == HttpURLConnection.HTTP_PARTIAL &&
                connection.getHeaderField("Content-Range").orEmpty().startsWith("bytes $done-")
            if (!append) {
                // Сервер не продолжил с нужного места: начинаем файл заново.
                part.delete()
                done = 0
                if (code == HttpURLConnection.HTTP_PARTIAL) throw IOException("Unexpected range")
            }
            connection.inputStream.use { input ->
                FileOutputStream(part, append).use { output ->
                    onProgress(done)
                    val buffer = ByteArray(65_536)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        done += read
                        if (done > size) throw IllegalStateException("file is larger than expected")
                        output.write(buffer, 0, read)
                        onProgress(done)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        /** Не меньше 10 минут без связи: туннель, паркинг, слабая сеть. */
        private const val MAX_FAILURES = 200
        private const val RETRY_MS = 3_000L
    }
}
