package com.rs.ca2.sdk

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.DERTaggedObject
import org.bouncycastle.asn1.DERUTCTime
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.util.encoders.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.util.Date

class HashSignTest {
    private val signingTime = Date(1_700_000_000_000L)

    @Test
    fun readsCertificateFromTheSecondAccountWhenTheFirstHasNone() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"status_code":404,"message":"Không có dữ liệu trong hệ thống"}"""))
        server.enqueue(MockResponse().setBody(certificateJson("CERTDATA", "ab-12")))
        server.start()
        val http = OkHttpClient()
        val client = HashSignClient(Ca2HttpClient(config(server), http))
        try {
            val certificate = client.getCertificate("001", "AB:12", "010")
            assertEquals("AB12", certificate.serialNumber)
            assertEquals(listOf("CERTDATA", "CA", "ROOT"), certificate.certificates)
            val first = JsonText.parse(server.takeRequest().body.readUtf8()) as Map<*, *>
            val second = JsonText.parse(server.takeRequest().body.readUtf8()) as Map<*, *>
            assertEquals("001", first["user_id"])
            assertEquals("010", second["user_id"])
            assertEquals("AB12", second["serial_number"])
            assertEquals("", second["transaction_id"])
        } finally {
            close(http, server)
        }
    }

    @Test
    fun sendsHashWithoutTimestampThenPollsUntilTheSignatureArrives() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"status_code":102,"message":"đang xử lý"}"""))
        server.enqueue(
            MockResponse().setBody("""{"status_code":200,"data":{"signatures":[{"signature_value":"abc def"}]}}"""),
        )
        server.start()
        val http = OkHttpClient()
        var now = 10_000L
        val client = HashSignClient(
            Ca2HttpClient(config(server), http),
            clock = { now },
            sleep = { now += it },
            randomSuffix = { 42 },
        )
        try {
            val signed = client.signAndWait(
                HashSignRequest(userId = "001", serialNumber = "AA", digestValue = "aGFzaA=="),
            )
            assertEquals("abcdef", signed.signature)
            assertTrue(signed.transactionId.startsWith("CA2"))
            val sign = JsonText.parse(server.takeRequest().body.readUtf8()) as Map<*, *>
            val file = (sign["sign_files"] as List<*>).first() as Map<*, *>
            assertEquals("aGFzaA==", file["data_to_be_signed"])
            assertEquals("hash", file["sign_type"])
            assertEquals("pdf", file["file_type"])
            assertEquals("", sign["time_stamp"])
            assertEquals("", sign["urlWebhook"])
            assertEquals("AA", sign["serial_number"])
            val status = JsonText.parse(server.takeRequest().body.readUtf8()) as Map<*, *>
            assertEquals(sign["transaction_id"], status["transaction_id"])
        } finally {
            close(http, server)
        }
    }

    @Test
    fun stopsBeforeAskingStatus() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"status_code":1001}"""))
        server.start()
        val http = OkHttpClient()
        val client = HashSignClient(Ca2HttpClient(config(server), http), clock = { 0 }, sleep = { })
        try {
            client.signAndWait(
                HashSignRequest("001", "AA", "aGFzaA==", shouldStop = { true }),
            )
            throw AssertionError("Cần dừng yêu cầu ký")
        } catch (error: Ca2Exception.Business) {
            assertEquals("Đã dừng yêu cầu ký.", error.message)
            assertEquals(1, server.requestCount)
        } finally {
            close(http, server)
        }
    }

    @Test
    fun placeholderKeepsSixteenKilobytesAndTheHashIgnoresIt() {
        val prepared = PdfSignature.prepare(
            classicPdf(),
            pageNumber = 1,
            rect = SignRect(36.0, 36.0, 184.0, 54.0),
            signerName = "Nguyen",
            reason = "CA2 Sign",
            signingTime = signingTime,
            fontBytes = roboto(),
        )
        val text = String(prepared.pdf, Charsets.ISO_8859_1)
        val contents = text.substring(prepared.placeholderAt + 1, prepared.placeholderEnd)
        assertEquals(PdfSignature.CONTENTS_BYTES * 2, contents.length)
        assertTrue(contents.all { it == '0' })
        assertTrue(text.contains("/Rect [36.00 36.00 220.00 90.00]"))
        val hash = PdfSignature.hashByteRange(prepared.pdf, prepared.byteRange)
        prepared.pdf[prepared.placeholderAt + 2] = 'f'.code.toByte()
        assertTrue(hash.contentEquals(PdfSignature.hashByteRange(prepared.pdf, prepared.byteRange)))
        prepared.pdf[20] = (prepared.pdf[20].toInt() xor 1).toByte()
        assertFalse(hash.contentEquals(PdfSignature.hashByteRange(prepared.pdf, prepared.byteRange)))
    }

    @Test
    fun timestampFailureDoesNotReturnASignedPdf() {
        val server = MockWebServer()
        val certificate = sampleCertificate()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    "get_certificate" in path -> MockResponse().setBody(certificateJson(certificate, "AA", withChain = false))
                    "/api/data/sign" in path -> MockResponse().setBody(
                        """{"status_code":200,"data":{"signature_value":"${Base64.toBase64String(byteArrayOf(9, 8, 7))}"}}""",
                    )
                    "get.aspx" in path -> MockResponse().setResponseCode(500).setBody("loi")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val http = OkHttpClient()
        val signer = Ca2HashSigner(Ca2HttpClient(config(server), http))
        try {
            signer.sign(
                pdf = classicPdf(),
                userId = "001",
                serialNumber = "AA",
                pageNumber = 1,
                rect = null,
                fontBytes = roboto(),
                signingTime = signingTime,
            )
            throw AssertionError("TSA lỗi thì không được trả PDF")
        } catch (error: Ca2Exception.Business) {
            assertEquals("Máy chủ dấu thời gian trả lỗi.", error.message)
        } finally {
            close(http, server)
        }
    }

    @Test
    fun writesThePdfOnlyAfterTheTimestampMatchesTheSignature() {
        val signature = byteArrayOf(9, 8, 7)
        val imprint = MessageDigest.getInstance("SHA-256").digest(signature)
        val server = MockWebServer()
        var signedHash = ""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    "get_certificate" in path -> MockResponse().setBody(certificateJson(sampleCertificate(), "AA", withChain = false))
                    "/api/data/sign" in path -> {
                        val body = JsonText.parse(request.body.readUtf8()) as Map<*, *>
                        val file = (body["sign_files"] as List<*>).first() as Map<*, *>
                        signedHash = file["data_to_be_signed"].toString()
                        assertEquals("hash", file["sign_type"])
                        assertEquals("", body["time_stamp"])
                        MockResponse().setBody(
                            """{"status_code":200,"data":{"signature_value":"${Base64.toBase64String(signature)}"}}""",
                        )
                    }
                    "get.aspx" in path -> {
                        assertEquals("application/timestamp-query", request.getHeader("Content-Type"))
                        MockResponse().setBody(Buffer().write(timeStampReply(imprint)))
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val http = OkHttpClient()
        val signer = Ca2HashSigner(Ca2HttpClient(config(server), http))
        try {
            val signed = signer.sign(
                pdf = classicPdf(),
                userId = "001",
                serialNumber = "aa",
                pageNumber = 1,
                rect = SignRect(36.0, 36.0, 184.0, 54.0),
                fontBytes = roboto(),
                signingTime = signingTime,
            )
            assertTrue(signed.transactionId.isNotEmpty())
            assertTrue(signedHash.isNotEmpty())
            val text = String(signed.pdf, Charsets.ISO_8859_1)
            assertTrue(text.contains("2a864886f70d010910020e"))
            assertFalse(text.contains("/Contents <" + "0".repeat(32)))
        } finally {
            close(http, server)
        }
    }

    private fun certificateJson(cert: String, serial: String, withChain: Boolean = true): String {
        val chain = if (withChain) ""","chain_data":{"ca_cert":"CA","root_cert":"ROOT"}""" else ""
        return """{"status_code":200,"data":{"user_certificates":[{"serial_number":"$serial","cert_id":"id-1","cert_data":"$cert"$chain}]}}"""
    }

    private fun sampleCertificate(): String {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val name = X500Name("CN=Nguyen Van A")
        val now = Date()
        val holder = JcaX509v3CertificateBuilder(
            name,
            BigInteger.ONE,
            Date(now.time - 60_000),
            Date(now.time + 86_400_000),
            name,
            keys.public,
        ).build(JcaContentSignerBuilder("SHA256withRSA").build(keys.private))
        return Base64.toBase64String(holder.encoded)
    }

    private fun timeStampReply(imprint: ByteArray): ByteArray {
        val tstInfo = DERSequence(
            arrayOf(
                ASN1Integer(1),
                ASN1ObjectIdentifier("1.2.3.4"),
                DERSequence(
                    arrayOf(
                        DERSequence(arrayOf(ASN1ObjectIdentifier(CmsSignature.SHA256_OID), DERNull.INSTANCE)),
                        DEROctetString(imprint),
                    ),
                ),
                ASN1Integer(7),
                DERUTCTime(signingTime),
            ),
        )
        val signedData = DERSequence(
            arrayOf(
                ASN1Integer(1),
                DERSequence(ASN1ObjectIdentifier(CmsSignature.SHA256_OID)),
                DERSequence(
                    arrayOf(
                        ASN1ObjectIdentifier("1.2.840.113549.1.9.16.1.4"),
                        DERTaggedObject(true, 0, DEROctetString(tstInfo.encoded)),
                    ),
                ),
            ),
        )
        val token = DERSequence(
            arrayOf(
                ASN1ObjectIdentifier(CmsSignature.SIGNED_DATA_OID),
                DERTaggedObject(true, 0, signedData),
            ),
        )
        return DERSequence(arrayOf(DERSequence(ASN1Integer(0)), token)).encoded
    }

    private fun classicPdf(): ByteArray {
        val objects = listOf(
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Count 1 /Kids [3 0 R] >>\nendobj\n",
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 400] >>\nendobj\n",
        )
        val body = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        objects.forEach { obj ->
            offsets += body.length
            body.append(obj)
        }
        val xrefAt = body.length
        body.append("xref\n0 ${objects.size + 1}\n")
        body.append("0000000000 65535 f \n")
        offsets.forEach { offset ->
            body.append(offset.toString().padStart(10, '0')).append(" 00000 n \n")
        }
        body.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\n")
        body.append("startxref\n$xrefAt\n%%EOF\n")
        return body.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private fun roboto(): ByteArray {
        val file = listOf(
            File("assets/fonts/Roboto-Regular.ttf"),
            File("../assets/fonts/Roboto-Regular.ttf"),
            File("../../assets/fonts/Roboto-Regular.ttf"),
        ).firstOrNull { it.isFile } ?: throw AssertionError("Không thấy Roboto-Regular.ttf")
        return file.readBytes()
    }

    private fun config(server: MockWebServer): Ca2Config {
        val base = server.url("/").toString()
        return Ca2Config(
            spId = "sp",
            spPassword = "secret",
            rmsBaseUrl = base.trimEnd('/'),
            tsaUrl = server.url("/get.aspx").toString(),
        )
    }

    private fun close(http: OkHttpClient, server: MockWebServer) {
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
        server.shutdown()
    }
}
