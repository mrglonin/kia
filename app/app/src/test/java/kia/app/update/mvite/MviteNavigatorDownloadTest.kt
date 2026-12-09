package kia.app.update.mvite

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class MviteNavigatorDownloadTest {
    @Test fun exactBytesRequiredAndHashed() {
        val bytes = "abc".toByteArray()
        val out = ByteArrayOutputStream()
        var progress = 0L
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            MviteNavigatorDownload.digestStream(bytes.inputStream(), out, 3, {}) { progress = it })
        assertArrayEquals(bytes, out.toByteArray())
        assertEquals(3, progress)
        for (size in listOf(2L, 4L)) assertThrows(IOException::class.java) {
            MviteNavigatorDownload.digestStream(bytes.inputStream(), null, size, {}) {}
        }
    }

    @Test fun cancelledTransfersStopBeforeWriting() {
        val out = ByteArrayOutputStream()
        assertThrows(CancellationException::class.java) {
            MviteNavigatorDownload.digestStream(ByteArrayInputStream(ByteArray(4)), out, 4,
                { throw CancellationException() }) {}
        }
        assertEquals(0, out.size())
    }
}
