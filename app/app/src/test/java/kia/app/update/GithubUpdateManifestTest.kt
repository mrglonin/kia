package kia.app.update

import java.io.IOException
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GithubUpdateManifestTest {
    private val manifest = """{"app":{"version_code":394,"sha256":"original digest","release_notes":"Текст"},"navigator":{"version_code":71011062}}"""
    @Test fun normalCloudPathNeverSpendsAPIQuota() {
        val routes = mutableListOf<String>()
        val component = GithubUpdateManifest.component("app") { routes += it; manifest }
        assertEquals(listOf(GithubUpdateManifest.RAW), routes)
        assertEquals("original digest", component.getString("sha256"))
        assertEquals("Текст", component.getString("release_notes"))
    }
    @Test fun apiFallbackReturnsIdenticalComponentFromRawOrContentsEnvelope() {
        val encoded = JSONObject().put("encoding","base64")
            .put("content",Base64.getMimeEncoder().encodeToString(manifest.toByteArray())).toString()
        for (fallback in listOf(manifest,encoded)) {
            val routes = mutableListOf<String>()
            val v = GithubUpdateManifest.component("navigator") { url ->
                routes += url
                if (url == GithubUpdateManifest.RAW) throw IOException("unavailable") else fallback
            }
            assertEquals(listOf(GithubUpdateManifest.RAW,GithubUpdateManifest.API),routes)
            assertEquals(71011062, v.getInt("version_code"))
        }
    }
    @Test fun invalidResponsesNeverProduceAnUpdate() {
        assertThrows(IOException::class.java) { GithubUpdateManifest.component("app") { "{}" } }
        assertThrows(IOException::class.java) { GithubUpdateManifest.component("app") { throw IOException("offline") } }
    }
    @Test fun ynkHasItsOwnComponentAndNeverFallsBackToTheOldNavigator() {
        val withYnk = """{"navigator":{"version_code":71011062},"ynk":{"version_code":800010300}}"""
        assertEquals(800010300, GithubUpdateManifest.component("ynk") { withYnk }.getInt("version_code"))
        assertThrows(IOException::class.java) { GithubUpdateManifest.component("ynk") { manifest } }
    }
}
