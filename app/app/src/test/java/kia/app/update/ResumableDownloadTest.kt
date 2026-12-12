package kia.app.update

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ResumableDownloadTest {
    @get:Rule val temp = TemporaryFolder()
    private val data = ByteArray(300_000) { (it * 31).toByte() }
    private val ranges = mutableListOf<String?>()

    /** Отдаёт файл и обрывает соединение после [cut] байтов; [ranged] — умеет ли сервер продолжать. */
    private fun connection(cut: Int, ranged: Boolean = true) = object : HttpURLConnection(URL("https://example.test/a")) {
        private val from get() = if (ranged) getRequestProperty("Range")?.filter(Char::isDigit)?.toInt() ?: 0 else 0
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode(): Int { ranges += getRequestProperty("Range"); return if (from > 0) 206 else 200 }
        override fun getHeaderField(name: String?) = if (from > 0 && name == "Content-Range") "bytes $from-" else null
        override fun getInputStream(): InputStream {
            val body = ByteArrayInputStream(data, from, cut)
            return object : InputStream() {
                override fun read(): Int = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int =
                    body.read(b, off, len).also { if (it < 0 && from + cut < data.size) throw IOException("reset") }
            }
        }
    }

    private fun part() = File(temp.root, "a.part")

    @Test fun continuesFromTheSamePlaceAfterABreak() {
        val seen = mutableListOf<Long>(); var waits = 0
        ResumableDownload({ connection(100_000) }, {}).fetch("u", part(), data.size.toLong(), { seen += it }, { waits++ })
        assertArrayEquals(data, part().readBytes())
        assertEquals(listOf(null, "bytes=100000-", "bytes=200000-"), ranges)
        assertEquals(2, waits)
        assertEquals(seen.sorted(), seen)
        assertEquals(data.size.toLong(), seen.last())
    }

    @Test fun startsOverWhenTheServerCannotContinue() {
        part().writeBytes(ByteArray(500))
        ResumableDownload({ connection(data.size, ranged = false) }, {}).fetch("u", part(), data.size.toLong(), {}, {})
        assertArrayEquals(data, part().readBytes())
    }

    @Test fun aServerErrorKeepsThePartAndAMissingFileFailsAtOnce() {
        part().writeBytes(data.copyOf(500))
        var tries = 0
        fun answer(status: Int) = object : HttpURLConnection(URL("https://example.test/a")) {
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun getResponseCode() = status
        }
        ResumableDownload({ if (tries++ == 0) answer(503) else connection(data.size - 500) }, {})
            .fetch("u", part(), data.size.toLong(), {}, {})
        assertArrayEquals(data, part().readBytes())
        assertEquals(listOf<String?>("bytes=500-"), ranges)
        part().writeBytes(data.copyOf(500)); tries = 0
        assertThrows(IllegalStateException::class.java) {
            ResumableDownload({ tries++; answer(404) }, {}).fetch("u", part(), data.size.toLong(), {}, {})
        }
        assertEquals(1, tries)
    }

    @Test fun givesUpWithoutNetworkButKeepsWhatItHas() {
        part().writeBytes(data.copyOf(500))
        var tries = 0
        assertThrows(IOException::class.java) {
            ResumableDownload({ tries++; throw IOException("offline") }, {}).fetch("u", part(), data.size.toLong(), {}, {})
        }
        assertEquals(200, tries)
        assertEquals(500L, part().length())
    }
}
