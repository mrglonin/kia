package kia.app.diagnostics

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URL
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection
import org.junit.Assert.*
import org.junit.Test

class SupportReportClientTest {
    private val id = "05005449-e7bb-4234-84b4-99ea9bf8c7ff"
    private val accepted = """{"id":"$id","accepted":true}"""
    private val payload = """{"id":"$id","topic":"media"}""".toByteArray()

    private class Connection(code: Int, val reply: String) : HttpsURLConnection(URL("https://localhost/")) {
        private val status = code
        var closed = false
        val written = ByteArrayOutputStream()
        override fun connect() {}
        override fun disconnect() { closed = true }
        override fun getCipherSuite() = "fixture"
        override fun usingProxy() = false
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
        override fun getResponseCode() = status
        override fun getInputStream() = ByteArrayInputStream(reply.toByteArray())
        override fun getOutputStream() = written
    }

    @Test fun requiresRealAcknowledgementForOriginalReportAndUsesFixedHttpsEndpoint() {
        for (code in listOf(200, 201)) {
            val connection = Connection(code, accepted)
            SupportReportClient.send(id, payload) { target ->
                assertEquals("https://glonin.kz/kia/", target.toString())
                connection
            }
            assertEquals("POST", connection.requestMethod)
            assertTrue(connection.getRequestProperty("Content-Type").startsWith("application/json"))
            assertFalse(connection.instanceFollowRedirects)
            assertTrue(connection.connectTimeout > 0 && connection.readTimeout > 0)
            assertArrayEquals(payload, connection.written.toByteArray())
            assertTrue(connection.closed)
        }
    }

    @Test fun rejectsUnrelatedMalformedAndOversizedReplies() {
        for (body in listOf(
            "{}", "[]", """{"id":"other","accepted":true}""", """{"id":"$id","accepted":false}""",
            """{"id":"$id","accepted":"true"}""", "$accepted garbage", "$accepted" + " ".repeat(8193),
        )) {
            val connection = Connection(201, body)
            val error = assertThrows(ReportFailure::class.java) { SupportReportClient.send(id, payload) { connection } }
            assertTrue(error.retryable)
            assertTrue(connection.closed)
        }
    }

    @Test fun rejectsRedirectsAndDistinguishesRetryableStatuses() {
        for ((status, retryable) in listOf(302 to false, 400 to false, 404 to false, 413 to false,
                408 to true, 429 to true, 503 to true)) {
            val connection = Connection(status, accepted)
            val error = assertThrows(ReportFailure::class.java) { SupportReportClient.send(id, payload) { connection } }
            assertEquals(retryable, error.retryable)
            assertTrue(connection.closed)
        }
    }

    @Test fun manualRetryUsesOriginalUuidAndSerializedBytes() {
        val packet = SupportReportPacket(id)
        var builds = 0
        var first: ByteArray? = null
        val build = { builds++; payload.copyOf() }
        assertThrows(java.io.IOException::class.java) {
            packet.submit(build) { sentId, bytes ->
                assertEquals(id, sentId)
                first = bytes
                throw java.io.IOException("acknowledgement lost")
            }
        }
        packet.submit(build) { sentId, bytes ->
            assertEquals(id, sentId)
            assertSame(first, bytes)
        }
        assertEquals(1, builds)
    }

    @Test fun rejectsOversizeBeforeOpeningAndAcceptsExactly48KiB() {
        for (data in listOf(ByteArray(0), ByteArray(48 * 1024 + 1))) {
            val error = assertThrows(ReportFailure::class.java) {
                SupportReportClient.send(id, data) { throw AssertionError("opened a connection") }
            }
            assertFalse(error.retryable)
        }
        SupportReportClient.send(id, ByteArray(48 * 1024)) { Connection(201, accepted) }
    }
}
