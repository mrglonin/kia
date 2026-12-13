package kia.app.maps

import java.io.IOException
import java.security.MessageDigest
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JunctionCatalogTest {
    @get:Rule val tmp = TemporaryFolder()
    private val blob = "4b 4a 58 31 50 c3 00 00 01 00 00 00 01 00 00 00 ae 03 0d 04 00 00 00 00 01 00 00 00 f8 2a f8 a7 00 40 38 08 f7 ff"
        .split(" ").map { it.toInt(16).toByte() }.toByteArray()
    private fun edition(b: ByteArray = blob) = MapEdition(MapRegion.all.first(), LocalDate.parse("2026-12-12"),
        b.size.toLong(), 1, MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) })

    @Test fun onlyKnownUniqueRegionsCanProvideAnInstallableFilename() {
        val e = edition()
        fun read(entries: String) = MapEdition.catalog("""{"format":1,"packages":[$entries]}""")
        assertEquals(e, read(e.json().toString())[e.region])
        assertEquals("kz-" + e.sha.take(16) + ".bin", e.filename)
        for (invalid in listOf(e.json().put("id", "../other"), e.json().put("size", 70_000_000),
            e.json().put("sha256", "bad"), e.json().put("count", -1), e.json().put("date", "today"))) {
            assertTrue(runCatching { read(invalid.toString()) }.isFailure)
        }
        assertTrue(runCatching { read("${e.json()},${e.json()}") }.isFailure)
    }

    @Test fun incompleteDamagedMislabeledAndCancelledDownloadsLeaveTheLastGoodFileInPlace() {
        val store = MapStore(tmp.root)
        val e = edition()
        assertTrue(store.installed().isEmpty())
        store.install(e, blob.inputStream()) {}
        val path = store.installed().single()
        val bad = blob.clone().apply { this[0] = 0 }
        for ((expect, bytes) in listOf(e to bad, e to blob.drop(1).toByteArray(), e to blob + 1.toByte(),
            edition(bad) to bad, e.copy(count = 2) to blob)) {
            assertThrows(IOException::class.java) { store.install(expect, bytes.inputStream()) {} }
            assertArrayEquals(blob, path.readBytes())
        }
        assertThrows(InterruptedException::class.java) {
            store.install(e, blob.inputStream()) { throw InterruptedException() }
        }
        assertArrayEquals(blob, path.readBytes())
        val fresh = blob.clone().apply { this[28] = 64 }
        store.install(edition(fresh), fresh.inputStream()) {}
        assertArrayEquals(fresh, path.readBytes())
        assertEquals(listOf(path), tmp.root.listFiles()!!.toList())
    }
}
