package kia.app.update

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PrivateUpdatesTest {
    private val mine = "0123456789ABCDEF01234567"
    private val key = PrivateUpdates.key(mine)
    private fun manifest(own: Int) = """{"app":{"version_code":402},"private":[
        {"adapter":"$key","app":{"version_code":$own},"ynk":{"version_code":800010213}}]}"""

    @Test fun onlyTheNamedAdapterSeesItsBuilds() {
        assertEquals(406, GithubUpdateManifest.component("app", key) { manifest(406) }.getInt("version_code"))
        assertEquals(800010213, GithubUpdateManifest.component("ynk", key) { manifest(406) }.getInt("version_code"))
        for (other in listOf("", PrivateUpdates.key("FEDCBA987654321001234567"))) {
            assertEquals(402, GithubUpdateManifest.component("app", other) { manifest(406) }.getInt("version_code"))
            assertThrows(java.io.IOException::class.java) { GithubUpdateManifest.component("ynk", other) { manifest(406) } }
        }
    }

    @Test fun aNewerPublicReleaseWins() {
        assertEquals(402, PrivateUpdates.select(JSONObject(manifest(400)), "app", key)!!.getInt("version_code"))
    }

    @Test fun brokenIdsNeverMatchAndTheManifestHoldsNoId() {
        for (bad in listOf(null, "", "123", "000000000000000000000000", "FFFFFFFFFFFFFFFFFFFFFFFF")) assertEquals("", PrivateUpdates.key(bad))
        assertEquals(key, PrivateUpdates.key(" ${mine.lowercase()} "))
        assertEquals(64, key.length)
        assertFalse(manifest(406).contains(mine))
        assertEquals(402, PrivateUpdates.select(JSONObject("""{"app":{"version_code":402},"private":[{"adapter":"","app":{"version_code":999}}]}"""), "app", "")!!.getInt("version_code"))
    }
}
