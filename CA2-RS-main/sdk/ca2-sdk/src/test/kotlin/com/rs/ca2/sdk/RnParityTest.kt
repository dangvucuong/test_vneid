package com.rs.ca2.sdk

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.Date

class RnParityTest {
    @Test
    fun trialProfileMatchesTheReactNativeRegistrationBody() {
        val reference = reactNative()
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("\"15|https://hop-dong\""))
        server.start()
        val http = OkHttpClient()
        val client = RegistrationClient(Ca2HttpClient(config(server), http))
        try {
            client.submitProfile(trialProfile())
            val body = server.takeRequest().body.readUtf8()
            assertEquals(reference.getValue("registrationBody"), body)
        } finally {
            close(http, server)
        }
    }

    @Test
    fun trialPdfHashMatchesTheReactNativeSigning() {
        val reference = reactNative()
        val prepared = File(reference.getValue("preparedPdf")).readBytes()
        val range = reference.getValue("byteRange").split(",").map { it.trim().toInt() }.toIntArray()
        val signingTime = Date(reference.getValue("signingTime").toLong())
        val digest = CmsSignature.authenticatedAttributes(
            PdfSignature.hashByteRange(prepared, range),
            signingTime,
        ).digestBase64
        assertEquals(reference.getValue("digestValue"), digest)

        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"status_code":200,"data":{"signature_value":"abc"}}"""))
        server.start()
        val http = OkHttpClient()
        val signer = HashSignClient(Ca2HttpClient(config(server), http), clock = { 1700000000000L }, randomSuffix = { 42 })
        try {
            signer.signAndWait(HashSignRequest(userId = "001090000001", serialNumber = "AA", digestValue = digest))
            val sign = JsonText.parse(server.takeRequest().body.readUtf8()) as Map<*, *>
            val file = (sign["sign_files"] as List<*>).first() as Map<*, *>
            assertEquals(reference.getValue("digestValue"), file["data_to_be_signed"])
            assertEquals("hash", file["sign_type"])
            assertEquals("pdf", file["file_type"])
            assertEquals("", sign["time_stamp"])
            assertEquals("", sign["urlWebhook"])
            assertEquals("001090000001", sign["user_id"])
        } finally {
            close(http, server)
        }
    }

    @Test
    fun kyMobilesignCodeMatchesTheReactNativeRequest() {
        val reference = reactNative()
        assertDirectCode(reference.getValue("directCodeQuery"))
        assertResolvedCode(reference.getValue("resolvedCodeQuery"))
    }

    private fun assertDirectCode(expectedQuery: String) {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("1"))
        server.start()
        val http = OkHttpClient()
        val confirmation = ExternalHashConfirmation(Ca2HttpClient(config(server), http))
        try {
            confirmation.confirm("KY-77", "device-1", "15", "123456")
            assertEquals(expectedQuery, server.takeRequest().requestUrl!!.query)
        } finally {
            close(http, server)
        }
    }

    private fun assertResolvedCode(expectedQuery: String) {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/Laydanhsachyeucauky_Mobilesign") ->
                        MockResponse().setBody("""[{"Code":"KY-77"}]""")
                    path.startsWith("/Ky_Mobilesign") -> MockResponse().setBody("1")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val http = OkHttpClient()
        val confirmation = ExternalHashConfirmation(Ca2HttpClient(config(server), http))
        try {
            val confirmed = confirmation.confirm("1", "device-1", "15", "123456")
            assertEquals("KY-77", confirmed.code)
            server.takeRequest()
            assertEquals(expectedQuery, server.takeRequest().requestUrl!!.query)
        } finally {
            close(http, server)
        }
    }

    private fun trialProfile(): RegistrationProfile {
        return RegistrationProfile(
            fullName = "Nguyễn Văn A",
            address = "1 Lê Lợi",
            city = "Hà Nội",
            phone = "0900000000",
            email = "a@example.com",
            citizenId = "001090000001",
            issuePlace = "Cục Cảnh sát",
            issueDate = "01/01/2020",
            deviceName = "Pixel",
            deviceType = "Android",
            os = "Android",
            osVersion = "14",
            deviceId = "device-1",
            employeeCode = "NV01",
            packageCode = "CA2RSCNFREE",
        )
    }

    private fun reactNative(): Map<String, String> {
        val script = locate("sdk/ca2-sdk/src/test/js/rn-doi-chieu.js")
        val process = ProcessBuilder("node", script.absolutePath)
            .directory(script.parentFile)
            .start()
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
        val error = process.errorStream.readBytes().toString(Charsets.UTF_8)
        val code = process.waitFor()
        if (code != 0) throw AssertionError(error.ifBlank { output })
        val parsed = JsonText.parse(output) as Map<*, *>
        return parsed.mapKeys { it.key.toString() }.mapValues { (_, value) ->
            when (value) {
                is List<*> -> value.joinToString(",")
                else -> value.toString()
            }
        }
    }

    private fun locate(relative: String): File {
        var dir = File("").absoluteFile
        repeat(6) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate
            dir = dir.parentFile ?: return candidate
        }
        return File(relative)
    }

    private fun config(server: MockWebServer): Ca2Config {
        val base = server.url("/").toString()
        return Ca2Config(
            spId = "sp-doi-chieu",
            spPassword = "secret-doi-chieu",
            registrationBaseUrl = base,
            signCoreBaseUrl = base,
            rmsBaseUrl = base.trimEnd('/'),
        )
    }

    private fun close(http: OkHttpClient, server: MockWebServer) {
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
        server.shutdown()
    }
}
