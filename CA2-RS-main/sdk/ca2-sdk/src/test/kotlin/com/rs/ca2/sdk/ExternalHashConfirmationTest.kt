package com.rs.ca2.sdk

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ExternalHashConfirmationTest {
    @Test
    fun confirmsPinWithoutAskingStatus() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("1"))
        server.start()
        val http = OkHttpClient()
        val client = ExternalHashConfirmation(Ca2HttpClient(config(server), http))
        try {
            val result = client.confirm("C9", "device-1", "15", "123456")
            assertEquals("C9", result.code)
            assertEquals("Xác thực thành công", result.message)
            val recorded = server.takeRequest()
            assertEquals(1, server.requestCount)
            assertEquals("/Ky_Mobilesign", recorded.path!!.substringBefore("?"))
            assertEquals("C9", recorded.requestUrl!!.queryParameter("Code"))
            assertEquals("device-1", recorded.requestUrl!!.queryParameter("device_id"))
            assertEquals("15", recorded.requestUrl!!.queryParameter("IDCTS"))
            assertEquals("123456", recorded.requestUrl!!.queryParameter("pincode"))
            assertEquals("{}", recorded.body.readUtf8())
            assertFalse(recorded.path!!.contains("status"))
        } finally {
            close(http, server)
        }
    }

    @Test
    fun placeholderCodeLoadsTheRealRequestThenConfirms() {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                assertFalse(path.contains("/api/data/status"))
                return when {
                    path.startsWith("/Laydanhsachyeucauky_Mobilesign") ->
                        MockResponse().setBody("""[{"Code":"REAL-1"}]""")
                    path.startsWith("/Ky_Mobilesign") -> {
                        assertEquals("REAL-1", request.requestUrl!!.queryParameter("Code"))
                        MockResponse().setBody(""""1"""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val http = OkHttpClient()
        val client = ExternalHashConfirmation(Ca2HttpClient(config(server), http))
        try {
            val result = client.confirm("1", "device-1", "15", "123456")
            assertEquals("REAL-1", result.code)
            assertEquals("Xác thực thành công", result.message)
        } finally {
            close(http, server)
        }
    }

    @Test
    fun wrongPinStopsWithoutStatus() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("-3"))
        server.start()
        val http = OkHttpClient()
        val client = ExternalHashConfirmation(Ca2HttpClient(config(server), http))
        try {
            client.confirm("C9", "device-1", "15", "123456")
            throw AssertionError("PIN sai phải dừng")
        } catch (error: Ca2Exception.Business) {
            assertEquals("-3", error.code)
            assertEquals("Mã PIN không đúng", error.message)
            assertEquals(1, server.requestCount)
            assertFalse(server.takeRequest().path!!.contains("status"))
        } finally {
            close(http, server)
        }
    }

    private fun config(server: MockWebServer): Ca2Config {
        return Ca2Config(
            spId = "sp",
            spPassword = "secret",
            signCoreBaseUrl = server.url("/").toString(),
        )
    }

    private fun close(http: OkHttpClient, server: MockWebServer) {
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
        server.shutdown()
    }
}
