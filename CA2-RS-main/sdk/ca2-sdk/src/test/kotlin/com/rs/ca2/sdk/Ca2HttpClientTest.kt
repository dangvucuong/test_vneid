package com.rs.ca2.sdk

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class Ca2HttpClientTest {
    private val config = Ca2Config(spId = "sp", spPassword = "secret")

    @Test
    fun postEmptyJsonSendsEmptyObject() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"ketqua":"1"}"""))
        server.start()
        val http = OkHttpClient()
        val client = Ca2HttpClient(config, http)
        try {
            val body = client.postEmptyJson(server.url("/api/APISigncore/CapnhatRegID").toString())
            val recorded = server.takeRequest()
            assertEquals("{}", recorded.body.readUtf8())
            assertEquals("POST", recorded.method)
            assertTrue(recorded.getHeader("Content-Type")!!.startsWith("application/json"))
            assertEquals("""{"ketqua":"1"}""", body)
        } finally {
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
            server.shutdown()
        }
    }

    @Test
    fun httpErrorKeepsStatusAndBody() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(500).setBody("loi may chu"))
        server.start()
        val http = OkHttpClient()
        val client = Ca2HttpClient(config, http)
        try {
            client.get(server.url("/rssp").toString())
            throw AssertionError("Cần báo lỗi HTTP")
        } catch (error: Ca2Exception.Http) {
            assertEquals(500, error.statusCode)
            assertEquals("loi may chu", error.responseBody)
        } finally {
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
            server.shutdown()
        }
    }

    @Test
    fun postRawSendsTimestampContentType() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("token"))
        server.start()
        val http = OkHttpClient()
        val client = Ca2HttpClient(config, http)
        try {
            val payload = byteArrayOf(0x30, 0x03)
            val bytes = client.postRaw(
                server.url("/get.aspx").toString(),
                "application/timestamp-query",
                payload,
            )
            val recorded = server.takeRequest()
            assertEquals("application/timestamp-query", recorded.getHeader("Content-Type"))
            assertEquals(2L, recorded.body.size)
            assertEquals("token", bytes.toString(Charsets.UTF_8))
        } finally {
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
            server.shutdown()
        }
    }

    @Test
    fun multipartUsesTheGivenFieldName() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("ok"))
        server.start()
        val http = OkHttpClient()
        val client = Ca2HttpClient(config, http)
        try {
            client.postMultipart(
                server.url("/api/data/upload").toString(),
                fieldName = "photo",
                fileName = "cccd.jpg",
                bytes = byteArrayOf(1, 2, 3),
                contentType = "image/jpeg",
            )
            val recorded = server.takeRequest()
            val raw = recorded.body.readUtf8()
            assertTrue(raw.contains("name=\"photo\""))
            assertTrue(raw.contains("filename=\"cccd.jpg\""))
        } finally {
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
            server.shutdown()
        }
    }

    @Test
    fun unreachableHostIsNetworkError() {
        val http = OkHttpClient.Builder()
            .connectTimeout(200, TimeUnit.MILLISECONDS)
            .callTimeout(1, TimeUnit.SECONDS)
            .build()
        val client = Ca2HttpClient(config, http)
        try {
            client.get("http://127.0.0.1:1/")
            throw AssertionError("Cần báo lỗi mạng")
        } catch (error: Ca2Exception.Network) {
            assertTrue(error.cause is java.io.IOException)
        } finally {
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
        }
    }
}
