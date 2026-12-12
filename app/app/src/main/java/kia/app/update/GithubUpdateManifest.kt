package kia.app.update

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import org.json.JSONObject

/** Both routes address updates/latest.json on the same public main branch. Never send credentials. */
internal object GithubUpdateManifest {
    const val RAW = "https://raw.githubusercontent.com/mrglonin/kia/main/updates/latest.json"
    const val API = "https://api.github.com/repos/mrglonin/kia/contents/updates/latest.json?ref=main"
    private const val MAX_BYTES = 1024 * 1024

    fun component(name: String, adapterKey: String = "", fetch: (String) -> String = ::read): JSONObject {
        require(name == "app" || name == "navigator" || name == "ynk")
        var last: Exception? = null
        for (source in listOf(RAW, API)) {
            try {
                var manifest = JSONObject(fetch(source))
                if (source == API && !manifest.has(name) && manifest.optString("encoding") == "base64") {
                    val content = Base64.getMimeDecoder().decode(manifest.getString("content"))
                    if (content.size > MAX_BYTES) throw IOException("Oversized manifest")
                    manifest = JSONObject(String(content, Charsets.UTF_8))
                }
                return PrivateUpdates.select(manifest, name, adapterKey) ?: throw IOException("No $name in manifest")
            } catch (ex: Exception) { last = ex }
        }
        throw IOException("Unable to read update manifest", last)
    }

    private fun read(address: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 8000
            connection.readTimeout = 12000
            connection.setRequestProperty("Accept", if (address == RAW) "application/json" else "application/vnd.github.raw+json")
            connection.setRequestProperty("Cache-Control", "max-age=0")
            connection.setRequestProperty("User-Agent", "KiaUpdater")
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            if (connection.contentLengthLong > MAX_BYTES) throw IOException("Oversized manifest")
            return connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > MAX_BYTES) throw IOException("Oversized manifest")
                    out.write(buffer, 0, count)
                }
                out.toString("UTF-8")
            }
        } finally { connection.disconnect() }
    }
}
