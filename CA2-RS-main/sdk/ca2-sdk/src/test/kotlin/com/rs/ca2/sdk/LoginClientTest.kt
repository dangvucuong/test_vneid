package com.rs.ca2.sdk

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginClientTest {
    @Test
    fun deviceCheckReadsTheActivationIdFromAJsonNumber() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("15"))
        server.enqueue(MockResponse().setBody("0"))
        server.enqueue(MockResponse().setBody("\"15\""))
        server.start()
        val http = OkHttpClient()
        val client = LoginClient(Ca2HttpClient(config(server), http))
        try {
            val bound = client.checkDevice("device-1")
            assertEquals("15", bound.idcts)
            val recorded = server.takeRequest()
            assertEquals("POST", recorded.method)
            assertEquals("{}", recorded.body.readUtf8())
            assertEquals("/Kiemtrathietbi", recorded.path!!.substringBefore("?"))
            assertEquals("device-1", recorded.requestUrl!!.queryParameter("device_id"))
            assertNull(client.checkDevice("device-1").idcts)
            assertNull(client.checkDevice("device-1").idcts)
        } finally {
            close(http, server)
        }
    }

    @Test
    fun pinCheckUsesTheDeviceAndActivationId() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("1"))
        server.enqueue(MockResponse().setBody("0"))
        server.start()
        val http = OkHttpClient()
        val client = LoginClient(Ca2HttpClient(config(server), http))
        try {
            assertTrue(client.hasPin("device-1", "15"))
            val recorded = server.takeRequest()
            assertEquals("/Kiemtramapin", recorded.path!!.substringBefore("?"))
            assertEquals("device-1", recorded.requestUrl!!.queryParameter("DeviceID"))
            assertEquals("15", recorded.requestUrl!!.queryParameter("idcts"))
            assertFalse(client.hasPin("device-1", "15"))
        } finally {
            close(http, server)
        }
    }

    @Test
    fun loginChecksTheDeviceThenSendsTheRegistrationPin() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("15"))
        server.enqueue(MockResponse().setBody("2"))
        server.start()
        val http = OkHttpClient()
        val client = LoginClient(Ca2HttpClient(config(server), http))
        try {
            val session = client.login("device-1", "123456")
            assertEquals("15", session.idcts)
            assertEquals("device-1", session.deviceId)
            assertEquals(2L, session.code)
            server.takeRequest()
            val login = server.takeRequest()
            assertEquals("/Dangnhap", login.path!!.substringBefore("?"))
            assertEquals("15", login.requestUrl!!.queryParameter("idcts"))
            assertEquals("device-1", login.requestUrl!!.queryParameter("device_id"))
            assertEquals("123456", login.requestUrl!!.queryParameter("pincode"))
            assertEquals("{}", login.body.readUtf8())
        } finally {
            close(http, server)
        }
    }

    @Test
    fun wrongPinAndInactiveDeviceStayOnTheAppMessages() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("15"))
        server.enqueue(MockResponse().setBody("-2"))
        server.enqueue(MockResponse().setBody("0"))
        server.start()
        val http = OkHttpClient()
        val client = LoginClient(Ca2HttpClient(config(server), http))
        try {
            try {
                client.login("device-1", "123456")
                throw AssertionError("PIN sai")
            } catch (error: Ca2Exception.Business) {
                assertEquals("-2", error.code)
                assertEquals("Mã PIN không chính xác!", error.message)
            }
            try {
                client.login("device-1", "123456")
                throw AssertionError("Chưa kích hoạt")
            } catch (error: Ca2Exception.Business) {
                assertEquals("Thiết bị chưa được kích hoạt", error.message)
            }
            assertEquals(3, server.requestCount)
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
