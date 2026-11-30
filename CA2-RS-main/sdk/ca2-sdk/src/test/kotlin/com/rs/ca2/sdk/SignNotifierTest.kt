package com.rs.ca2.sdk

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignNotifierTest {
    @Test
    fun ignoresPushWhenNoHashSessionIsOpen() {
        val asked = mutableListOf<String>()
        val notifier = SignNotifier(
            Ca2HttpClient(Ca2Config(spId = "sp", spPassword = "secret"), OkHttpClient()),
            SignNotice { },
            onPinRequired = { asked += it },
        )
        assertFalse(notifier.onPush(mapOf("code" to "C9")))
        assertTrue(asked.isEmpty())
    }

    @Test
    fun asksPinOnceWhileTheLocalHashSessionIsOpen() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("1"))
        server.start()
        val asked = mutableListOf<String>()
        val http = OkHttpClient()
        val notifier = SignNotifier(Ca2HttpClient(config(server), http), SignNotice { }, onPinRequired = { asked += it })
        try {
            notifier.begin("device-1", "15")
            assertTrue(notifier.onPush(mapOf("code" to "C9")))
            assertFalse(notifier.onPush(mapOf("code" to "C10")))
            assertEquals(listOf("C9"), asked)
            notifier.submitPin("123456")
            assertTrue(notifier.pinVerified)
            val recorded = server.takeRequest()
            assertEquals("/Ky_Mobilesign", recorded.path!!.substringBefore("?"))
            assertEquals("C9", recorded.requestUrl!!.queryParameter("Code"))
            assertEquals("123456", recorded.requestUrl!!.queryParameter("pincode"))
            assertEquals(1, server.requestCount)
        } finally {
            close(http, server)
        }
    }

    @Test
    fun codeOneUsesThePendingRequestThenKeepsWaiting() {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                assertFalse(path.contains("/api/data/status"))
                return when {
                    path.startsWith("/Laydanhsachyeucauky_Mobilesign") ->
                        MockResponse().setBody("""[{"Code":"REAL-9"}]""")
                    path.startsWith("/Ky_Mobilesign") -> {
                        assertEquals("REAL-9", request.requestUrl!!.queryParameter("Code"))
                        MockResponse().setBody("1")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val http = OkHttpClient()
        val notifier = SignNotifier(Ca2HttpClient(config(server), http), SignNotice { })
        try {
            notifier.begin("device-1", "15")
            notifier.onPush(mapOf("code" to "1"))
            notifier.submitPin("123456")
            assertTrue(notifier.pinVerified)
            assertFalse(notifier.cancelled)
        } finally {
            close(http, server)
        }
    }

    @Test
    fun wrongPinAndCancelStayInsideTheSessionRules() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("-3"))
        server.enqueue(MockResponse().setBody("-4"))
        server.start()
        val http = OkHttpClient()
        val notifier = SignNotifier(Ca2HttpClient(config(server), http), SignNotice { })
        try {
            notifier.begin("device-1", "15")
            notifier.onPush(mapOf("code" to "C9"))
            try {
                notifier.submitPin("123456")
                throw AssertionError("PIN sai")
            } catch (error: Ca2Exception.Business) {
                assertEquals("Sai PIN", error.message)
            }
            assertFalse(notifier.pinVerified)
            try {
                notifier.submitPin("123456")
                throw AssertionError("Hủy yêu cầu")
            } catch (error: Ca2Exception.Business) {
                assertEquals("-4", error.code)
                assertEquals("Hủy yêu cầu", error.message)
            }
            assertTrue(notifier.cancelled)
        } finally {
            close(http, server)
        }
    }

    @Test
    fun publishesThePushTokenFromTheHost() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("1"))
        server.start()
        val http = OkHttpClient()
        val notifier = SignNotifier(Ca2HttpClient(config(server), http), SignNotice { })
        try {
            notifier.setPushToken("fcm-1", "device-1")
            val recorded = server.takeRequest()
            assertEquals("/CapnhatRegID", recorded.path!!.substringBefore("?"))
            assertEquals("fcm-1", recorded.requestUrl!!.queryParameter("regid"))
            assertEquals("device-1", recorded.requestUrl!!.queryParameter("device_id"))
            assertEquals("fcm-1", notifier.pushToken)
        } finally {
            close(http, server)
        }
    }

    @Test
    fun signedPdfNotifiesLocallyAndCallsBack() {
        val notices = mutableListOf<String>()
        val signed = mutableListOf<String>()
        val notifier = SignNotifier(
            Ca2HttpClient(Ca2Config(spId = "sp", spPassword = "secret"), OkHttpClient()),
            SignNotice { notices += it },
            onSigned = { signed += it },
        )
        notifier.notifySigned("CA2-1")
        assertEquals(listOf(SignNotifier.SUCCESS_TEXT), notices)
        assertEquals(listOf("CA2-1"), signed)
        assertEquals("Ký CA2 RS thành công", notices.single())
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
