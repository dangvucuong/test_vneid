package com.rs.ca2.sdk

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RegistrationClientTest {
    private val config = Ca2Config(
        spId = "sp",
        spPassword = "secret",
        registrationBaseUrl = "https://register.test/api/data/",
        signCoreBaseUrl = "https://sign.test/api/APISigncore/",
    )

    @Test
    fun listsPackagesWithTheAppKeyAndPostWithoutBody() {
        val server = startedServer(
            MockResponse().setBody(
                """[{"MaGoi":"CA2RSCNFREE","TenSP":"Gói cá nhân","LoaiCTS":"Cá nhân","Thoigian":12,"Thanhtien":0},{"TenSP":"thiếu mã"}]""",
            ),
        )
        val http = OkHttpClient()
        val client = RegistrationClient(Ca2HttpClient(redirect(config, server), http))
        try {
            val packages = client.listServicePackages("khoa-goi")
            val recorded = server.takeRequest()
            assertEquals("POST", recorded.method)
            assertEquals(0L, recorded.body.size)
            assertEquals("khoa-goi", recorded.requestUrl!!.queryParameter("keyxt"))
            assertTrue(recorded.path!!.startsWith("/GetDSGoiDV_RS"))
            assertEquals(1, packages.size)
            assertEquals("CA2RSCNFREE", packages[0].code)
            assertEquals("Cá nhân", packages[0].certificateType)
            assertEquals(12, packages[0].months)
            assertEquals(0.0, packages[0].price, 0.0)
        } finally {
            close(http, server)
        }
    }

    @Test
    fun submitsProfileAndKeepsIdcts() {
        val server = startedServer(MockResponse().setBody(""""15|https://files.test/hop-dong.pdf""""))
        val http = OkHttpClient()
        val client = RegistrationClient(Ca2HttpClient(redirect(config, server), http))
        try {
            val submitted = client.submitProfile(sampleProfile())
            val body = JsonText.parse(server.takeRequest().body.readUtf8()) as Map<*, *>
            assertEquals("Nguyen Van A", body["HoTen"])
            assertEquals("a@b.c", body["Email"])
            assertEquals("0900", body["DienThoai"])
            assertEquals("001", body["CCCD"])
            assertEquals("Noi cap", body["Noicap"])
            assertEquals("01/01/2024", body["Ngaycap"])
            assertEquals("device-1", body["soseri"])
            assertEquals("NV01", body["TKKinhdoanh"])
            assertEquals("", body["makd"])
            assertEquals("CA2RSCNFREE", body["MaGoiDV"])
            assertEquals("", body["contractNo"])
            assertEquals("15", submitted.idcts)
            assertEquals("https://files.test/hop-dong.pdf", submitted.contractLink)
            assertEquals("15", client.idcts)
            assertEquals("device-1", client.deviceId)
        } finally {
            close(http, server)
        }
    }

    @Test
    fun registrationDuplicateCitizenIdIsBusinessError() {
        val server = startedServer(MockResponse().setBody("-1001"))
        val http = OkHttpClient()
        val client = RegistrationClient(Ca2HttpClient(redirect(config, server), http))
        try {
            client.submitProfile(sampleProfile())
            throw AssertionError("Cần báo CCCD đã đăng ký")
        } catch (error: Ca2Exception.Business) {
            assertEquals("-1001", error.code)
            assertEquals("Số CCCD đã được đăng ký trên thiết bị khác.", error.message)
        } finally {
            close(http, server)
        }
    }

    @Test
    fun uploadsFrontPhotoLikeTheApp() {
        val server = startedServer(MockResponse().setBody("1"))
        val http = OkHttpClient()
        val client = RegistrationClient(Ca2HttpClient(redirect(config, server), http))
        try {
            client.uploadIdPhoto("001", "15", IdPhotoSide.FRONT, byteArrayOf(1, 2, 3))
            val recorded = server.takeRequest()
            val url = recorded.requestUrl!!
            assertEquals("001", url.queryParameter("mst"))
            assertEquals("15", url.queryParameter("idcts"))
            assertEquals("capture1.png", url.queryParameter("filename"))
            val raw = recorded.body.readUtf8()
            assertTrue(raw.contains("name=\"photo\""))
            assertTrue(raw.contains("filename=\"capture1.png\""))
            assertTrue(raw.contains("name=\"Content-Type\""))
        } finally {
            close(http, server)
        }
    }

    @Test
    fun submitsMrzThenEkycWithTheSameStringWrappingAsTheApp() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"ok":1}"""))
        server.enqueue(MockResponse().setBody("1"))
        server.start()
        val http = OkHttpClient()
        val client = RegistrationClient(Ca2HttpClient(redirect(config, server), http))
        val mrz = """{"docNo":"001"}"""
        val card = """{"eidNumber":"001"}"""
        val nfc = """{"requestId":"req-9"}"""
        try {
            client.submitMrz(
                "device-1",
                MrzScan(documentNumber = "001", dateOfBirth = "900101", dateOfExpiry = "300101"),
            )
            client.submitEkyc(
                EkycSubmission(
                    idcts = "15",
                    deviceId = "device-1",
                    mrzJson = mrz,
                    cardInfoJson = card,
                    nfcJson = nfc,
                    isValidIdCard = true,
                    faceMatching = true,
                    verifyId = false,
                ),
            )
            val mrzRequest = server.takeRequest()
            assertEquals("device-1", mrzRequest.requestUrl!!.queryParameter("DeviceID"))
            val mrzBody = JsonText.parse(mrzRequest.body.readUtf8()) as Map<*, *>
            assertEquals("001", mrzBody["docNo"])
            assertEquals("900101", mrzBody["dob"])
            val ekyc = JsonText.parse(server.takeRequest().body.readUtf8()) as Map<*, *>
            assertEquals(15L, ekyc["IDCTS"])
            assertEquals("\"$mrz\"", ekyc["MRZ"])
            assertEquals("\"$card\"", ekyc["Card_info"])
            assertEquals("\"$nfc\"", ekyc["NFC_read"])
            assertEquals("req-9", ekyc["request_id"])
            assertEquals(true, ekyc["isValidIdCard"])
            assertEquals(false, ekyc["verifyID"])
        } finally {
            close(http, server)
        }
    }

    @Test
    fun bindsDeviceThenConfirmsOtpWithoutSendingIt() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(""""-2""""))
        server.start()
        val http = OkHttpClient()
        val client = RegistrationClient(Ca2HttpClient(redirect(config, server), http))
        try {
            client.bindDevice("15", "device-1", "fcm-1")
            throw AssertionError("Cần báo thiết bị đã tồn tại")
        } catch (error: Ca2Exception.Business) {
            assertEquals("-2", error.code)
            assertEquals("Thiết bị đã tồn tại trong hệ thống", error.message)
        }
        server.enqueue(MockResponse().setBody("1"))
        server.enqueue(MockResponse().setBody("1"))
        try {
            client.confirmOtp("0000", "1111", "15", "device-1", "fcm-1")
            throw AssertionError("OTP sai không được gọi mạng")
        } catch (error: Ca2Exception.Business) {
            assertEquals("otp", error.code)
        }
        assertEquals(1, server.requestCount)
        client.bindDevice("15", "device-1", "fcm-1")
        client.confirmOtp("1111", "1111", "15", "device-1", "fcm-1")
        server.takeRequest()
        val bind = server.takeRequest()
        val activate = server.takeRequest()
        assertTrue(bind.path!!.startsWith("/Ketnoithietbi_mobilesign"))
        assertEquals("fcm-1", bind.requestUrl!!.queryParameter("regid"))
        assertEquals("device-1", bind.requestUrl!!.queryParameter("devid"))
        assertTrue(activate.path!!.startsWith("/Kichhoatthietbi"))
        assertFalse(activate.path!!.contains("otp="))
        assertEquals("{}", bind.body.readUtf8())
        assertEquals("{}", activate.body.readUtf8())
        assertEquals(RegistrationResult("15", "device-1"), client.result())
    }

    @Test
    fun setsPinOfAtLeastSixDigitsThenPublishesThePushToken() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("1"))
        server.enqueue(MockResponse().setBody("1"))
        server.start()
        val http = OkHttpClient()
        val client = RegistrationClient(Ca2HttpClient(redirect(config, server), http))
        try {
            client.setPin("15", "device-1", "12345")
            throw AssertionError("PIN ngắn phải bị chặn")
        } catch (error: Ca2Exception.Business) {
            assertEquals("pin", error.code)
            assertEquals("Vui lòng nhập mã PIN", error.message)
        }
        assertEquals(0, server.requestCount)
        client.setPin("15", "device-1", "123456")
        val pin = server.takeRequest()
        assertTrue(pin.path!!.startsWith("/thietlapmapin"))
        assertEquals("123456", pin.requestUrl!!.queryParameter("pincode"))
        assertEquals("device-1", pin.requestUrl!!.queryParameter("device_id"))
        val result = client.updatePushToken("device-1", "fcm-1")
        val token = server.takeRequest()
        assertTrue(token.path!!.startsWith("/CapnhatRegID"))
        assertEquals("device-1", token.requestUrl!!.queryParameter("device_id"))
        assertEquals("fcm-1", token.requestUrl!!.queryParameter("regid"))
        assertEquals(RegistrationResult("15", "device-1"), result)
    }

    private fun sampleProfile() = RegistrationProfile(
        fullName = "Nguyen Van A",
        address = "Ha Noi",
        city = "Ha Noi",
        phone = "0900",
        email = "a@b.c",
        citizenId = "001",
        issuePlace = "Noi cap",
        issueDate = "01/01/2024",
        deviceName = "Pixel",
        deviceType = "Google",
        os = "Android",
        osVersion = "14",
        deviceId = "device-1",
        employeeCode = " NV01 ",
        packageCode = "CA2RSCNFREE",
    )

    private fun startedServer(response: MockResponse): MockWebServer {
        val server = MockWebServer()
        server.enqueue(response)
        server.start()
        return server
    }

    private fun redirect(config: Ca2Config, server: MockWebServer): Ca2Config {
        val base = server.url("/").toString()
        return Ca2Config(
            spId = config.spId,
            spPassword = config.spPassword,
            registrationBaseUrl = base,
            signCoreBaseUrl = base,
            rmsBaseUrl = config.rmsBaseUrl,
            tsaUrl = config.tsaUrl,
        )
    }

    private fun close(http: OkHttpClient, server: MockWebServer) {
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
        server.shutdown()
    }
}
