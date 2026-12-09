package kia.app.diagnostics

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

internal class ReportFailure(val retryable: Boolean, message: String) : IOException(message)

/** Retains the exact serialized report when the server's acknowledgement is lost. */
internal class SupportReportPacket(val id: String) {
    private var bytes: ByteArray? = null

    fun submit(build: () -> ByteArray, send: (String, ByteArray) -> Unit) {
        val body = bytes ?: build().also { bytes = it }
        send(id, body)
    }

    fun clear() { bytes = null }
}

internal object SupportReportClient {
    private const val URL_TEXT = "https://glonin.kz/kia/"
    private const val MAX_REPORT = 48 * 1024
    private const val MAX_REPLY = 8 * 1024

    fun send(id: String, payload: ByteArray, open: (URL) -> HttpsURLConnection = {
        it.openConnection() as HttpsURLConnection
    }) {
        if (payload.isEmpty() || payload.size > MAX_REPORT)
            throw ReportFailure(false, "Размер отчёта выходит за допустимые пределы.")
        val connection = open(URL(URL_TEXT))
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.requestMethod = "POST"
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            val status = connection.responseCode
            if (status != 200 && status != 201) {
                val retryable = status == 408 || status == 425 || status == 429 || status in 500..599
                val text = when {
                    status == 429 -> "Слишком много запросов. Подождите перед повтором."
                    status == 413 -> "Сервер отклонил размер отчёта."
                    status in 300..399 -> "Сервер запросил перенаправление. Kia его не выполняет."
                    else -> "Сервер поддержки вернул HTTP $status."
                }
                throw ReportFailure(retryable, text)
            }
            val body = connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(1024)
                val deadline = System.nanoTime() + 15_000_000_000L
                while (true) {
                    if (System.nanoTime() - deadline >= 0) throw IOException("Response timed out")
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > MAX_REPLY) throw invalidReply()
                    out.write(buffer, 0, count)
                }
                out.toString("UTF-8")
            }
            val response = try {
                val token = JSONTokener(body)
                val value = token.nextValue() as? JSONObject ?: throw invalidReply()
                if (token.nextClean() != '\u0000') throw invalidReply()
                value
            } catch (_: JSONException) { throw invalidReply() }
            if (response.opt("accepted") != true || response.opt("id") != id) throw invalidReply()
        } finally {
            connection.disconnect()
        }
    }

    private fun invalidReply() = ReportFailure(true, "Сервер не подтвердил номер этого отчёта.")
}
