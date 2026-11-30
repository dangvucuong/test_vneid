package com.rs.ca2.sdk

import org.bouncycastle.asn1.ASN1Primitive
import java.util.Date

/**
 * Ký file PDF chọn trên máy. Hash do máy tạo, rồi hỏi `/api/data/status`
 * đến khi có chữ ký, lấy TSA và ghi PDF. TSA lỗi thì không trả file.
 * Hash từ nguồn khác dùng [ExternalHashConfirmation], không gọi `sign`.
 */
class Ca2HashSigner(
    private val http: Ca2HttpClient,
    private val remote: HashSignClient = HashSignClient(http),
) {
    fun sign(
        pdf: ByteArray,
        userId: String,
        serialNumber: String,
        pageNumber: Int,
        rect: SignRect?,
        fontBytes: ByteArray,
        fallbackUserId: String = "",
        reason: String = "CA2 Sign",
        signingTime: Date = Date(),
        onStatus: (String) -> Unit = {},
        shouldStop: () -> Boolean = { false },
        pinVerified: () -> Boolean = { false },
        notifier: SignNotifier? = null,
    ): SignedPdf {
        try {
            return signLocal(
                pdf, userId, serialNumber, pageNumber, rect, fontBytes, fallbackUserId,
                reason, signingTime, onStatus, shouldStop, pinVerified, notifier,
            )
        } finally {
            notifier?.end()
        }
    }

    private fun signLocal(
        pdf: ByteArray,
        userId: String,
        serialNumber: String,
        pageNumber: Int,
        rect: SignRect?,
        fontBytes: ByteArray,
        fallbackUserId: String,
        reason: String,
        signingTime: Date,
        onStatus: (String) -> Unit,
        shouldStop: () -> Boolean,
        pinVerified: () -> Boolean,
        notifier: SignNotifier?,
    ): SignedPdf {
        onStatus("Đang lấy chứng thư đã kích hoạt...")
        val certificate = remote.getCertificate(userId, serialNumber, fallbackUserId)
        onStatus("Đang băm PDF trên máy...")
        val signerName = CmsSignature.commonName(certificate.certificates).ifBlank { userId.trim() }
        val prepared = PdfSignature.prepare(
            pdfBytes = pdf,
            pageNumber = pageNumber,
            rect = rect,
            signerName = signerName,
            reason = reason,
            signingTime = signingTime,
            fontBytes = fontBytes,
        )
        val certificateDers = certificate.certificates.map { CmsSignature.decodeBase64(it) }
        if (certificateDers.isEmpty() || certificateDers.first().isEmpty()) {
            throw Ca2Exception.Business("cert", "Chứng thư không có dữ liệu X.509.")
        }
        val attributes = CmsSignature.authenticatedAttributes(
            PdfSignature.hashByteRange(prepared.pdf, prepared.byteRange),
            signingTime,
        )
        onStatus("Đang gửi mã băm sang CA2 RS...")
        val signed = remote.signAndWait(
            HashSignRequest(
                userId = userId.trim(),
                serialNumber = certificate.serialNumber,
                digestValue = attributes.digestBase64,
                shouldStop = { shouldStop() || notifier?.cancelled == true },
                pinVerified = { pinVerified() || notifier?.pinVerified == true },
            ),
            onStatus,
        )
        onStatus("Đang lấy dấu thời gian...")
        val token = requestTimeStamp(signed.signature)
        onStatus("Đang ghép chữ ký vào PDF trên máy...")
        val signature = CmsSignature.decodeBase64(signed.signature)
        val cms = CmsSignature.buildCms(certificateDers, attributes.attributes, signature, token)
        val written = SignedPdf(
            pdf = PdfSignature.embed(prepared, cms),
            transactionId = signed.transactionId,
        )
        notifier?.notifySigned(written.transactionId)
        return written
    }

    private fun requestTimeStamp(signatureBase64: String): ASN1Primitive {
        val signature = CmsSignature.decodeBase64(signatureBase64)
        val query = try {
            CmsSignature.timeStampQuery(signature)
        } catch (error: Ca2Exception) {
            throw error
        }
        val reply = try {
            http.postRaw(
                http.config.tsaUrl,
                "application/timestamp-query",
                query,
                accept = "application/timestamp-reply",
            )
        } catch (error: Ca2Exception.Network) {
            throw Ca2Exception.Business("tsa", "Không kết nối được máy chủ dấu thời gian.")
        } catch (error: Ca2Exception.Http) {
            throw Ca2Exception.Business("tsa", "Máy chủ dấu thời gian trả lỗi.")
        }
        return CmsSignature.timeStampToken(reply, CmsSignature.hashedSignature(signature))
    }
}

class SignedPdf(
    val pdf: ByteArray,
    val transactionId: String,
)
