package com.rs.ca2.sdk

import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.ASN1TaggedObject
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.DERTaggedObject
import org.bouncycastle.asn1.DERUTCTime
import org.bouncycastle.asn1.DLSet
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.util.encoders.Base64
import org.bouncycastle.util.encoders.Hex
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Date

internal object CmsSignature {
    const val SHA256_OID = "2.16.840.1.101.3.4.2.1"
    const val RSA_OID = "1.2.840.113549.1.1.1"
    const val DATA_OID = "1.2.840.113549.1.7.1"
    const val SIGNED_DATA_OID = "1.2.840.113549.1.7.2"
    const val CONTENT_TYPE_OID = "1.2.840.113549.1.9.3"
    const val MESSAGE_DIGEST_OID = "1.2.840.113549.1.9.4"
    const val SIGNING_TIME_OID = "1.2.840.113549.1.9.5"
    const val TIME_STAMP_TOKEN_OID = "1.2.840.113549.1.9.16.2.14"

    fun commonName(certificates: List<String>): String {
        val first = certificates.firstOrNull { it.isNotBlank() } ?: return ""
        val holder = X509CertificateHolder(decodeBase64(first))
        val common = holder.subject.getRDNs(BCStyle.CN).firstOrNull()
        if (common != null) {
            val text = IETFUtils.valueToString(common.first.value).trim()
            if (text.isNotEmpty()) return text
        }
        return X500Name.getInstance(holder.subject).toString()
    }

    fun authenticatedAttributes(messageDigest: ByteArray, signingTime: Date): AttributeSet {
        val attributes = DERSet(
            arrayOf<ASN1Encodable>(
                attribute(CONTENT_TYPE_OID, ASN1ObjectIdentifier(DATA_OID)),
                attribute(SIGNING_TIME_OID, DERUTCTime(signingTime)),
                attribute(MESSAGE_DIGEST_OID, DEROctetString(messageDigest)),
            ),
        )
        val der = attributes.encoded
        return AttributeSet(attributes, Base64.toBase64String(sha256(der)))
    }

    fun buildCms(
        certificateDers: List<ByteArray>,
        attributes: DERSet,
        signature: ByteArray,
        timeStampToken: ASN1Encodable?,
    ): ByteArray {
        val identity = signerIdentity(certificateDers.first())
        val fields = ASN1EncodableVector()
        fields.add(ASN1Integer(1))
        fields.add(DERSequence(arrayOf(identity.first, identity.second)))
        fields.add(algorithm(SHA256_OID))
        fields.add(DERTaggedObject(false, 0, attributes))
        fields.add(algorithm(RSA_OID))
        fields.add(DEROctetString(signature))
        if (timeStampToken != null) {
            fields.add(
                DERTaggedObject(
                    false,
                    1,
                    DLSet(ASN1EncodableVector().apply {
                        add(attribute(TIME_STAMP_TOKEN_OID, timeStampToken))
                    }),
                ),
            )
        }
        val signerInfo = DERSequence(fields)
        val certificates = DLSet(ASN1EncodableVector().apply {
            certificateDers.forEach { add(ASN1Primitive.fromByteArray(it)) }
        })
        val signedData = DERSequence(
            arrayOf(
                ASN1Integer(1),
                DERSet(algorithm(SHA256_OID)),
                DERSequence(ASN1ObjectIdentifier(DATA_OID)),
                DERTaggedObject(false, 0, certificates),
                DERSet(signerInfo),
            ),
        )
        val contentInfo = DERSequence(
            arrayOf(
                ASN1ObjectIdentifier(SIGNED_DATA_OID),
                DERTaggedObject(true, 0, signedData),
            ),
        )
        return contentInfo.encoded
    }

    fun cmsHex(der: ByteArray): String = Hex.toHexString(der)

    fun timeStampQuery(signature: ByteArray, nonce: ByteArray = randomNonce()): ByteArray {
        if (signature.isEmpty()) {
            throw Ca2Exception.Business("tsa", "Không có chữ ký để lấy dấu thời gian.")
        }
        val hashed = sha256(signature)
        val imprint = DERSequence(
            arrayOf(
                algorithm(SHA256_OID),
                DEROctetString(hashed),
            ),
        )
        val request = DERSequence(
            arrayOf(
                ASN1Integer(1),
                imprint,
                ASN1Integer(positive(nonce)),
                org.bouncycastle.asn1.ASN1Boolean.TRUE,
            ),
        )
        return request.encoded
    }

    fun hashedSignature(signature: ByteArray): ByteArray = sha256(signature)

    fun timeStampToken(reply: ByteArray, hashedMessage: ByteArray): ASN1Primitive {
        val parsed = try {
            ASN1Primitive.fromByteArray(reply)
        } catch (error: Exception) {
            throw Ca2Exception.Business("tsa", "Máy chủ dấu thời gian trả dữ liệu không đọc được.")
        }
        val sequence = parsed as? ASN1Sequence
            ?: throw Ca2Exception.Business("tsa", "Máy chủ dấu thời gian trả dữ liệu không đọc được.")
        val statusSeq = sequence.getObjectAt(0) as? ASN1Sequence
        val status = (statusSeq?.getObjectAt(0) as? ASN1Integer)?.value?.toInt() ?: -1
        if (sequence.size() < 2 || (status != 0 && status != 1)) {
            throw Ca2Exception.Business("tsa", "Máy chủ dấu thời gian từ chối yêu cầu.")
        }
        val token = sequence.getObjectAt(1).toASN1Primitive()
        val imprint = try {
            imprintFromToken(token)
        } catch (error: Exception) {
            throw Ca2Exception.Business("tsa", "Dấu thời gian không đúng cấu trúc.")
        }
        if (!imprint.contentEquals(hashedMessage)) {
            throw Ca2Exception.Business("tsa", "Dấu thời gian không khớp chữ ký.")
        }
        return token
    }

    fun decodeBase64(value: String): ByteArray {
        val cleaned = value
            .replace("-----BEGIN CERTIFICATE-----", "")
            .replace("-----END CERTIFICATE-----", "")
            .replace(Regex("\\s+"), "")
        if (cleaned.isEmpty()) return ByteArray(0)
        return Base64.decode(cleaned)
    }

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun imprintFromToken(token: ASN1Encodable): ByteArray {
        val contentInfo = ASN1Sequence.getInstance(token)
        val signedData = ASN1Sequence.getInstance(ASN1TaggedObject.getInstance(contentInfo.getObjectAt(1)), true)
        val encap = ASN1Sequence.getInstance(signedData.getObjectAt(2))
        val content = ASN1TaggedObject.getInstance(encap.getObjectAt(1)).baseObject
        val info = if (content is ASN1OctetString) {
            ASN1Sequence.getInstance(ASN1Primitive.fromByteArray(content.octets))
        } else {
            ASN1Sequence.getInstance(content)
        }
        val imprint = ASN1Sequence.getInstance(info.getObjectAt(2))
        return ASN1OctetString.getInstance(imprint.getObjectAt(1)).octets
    }

    private fun signerIdentity(certDer: ByteArray): Pair<ASN1Encodable, ASN1Encodable> {
        val certificate = ASN1Sequence.getInstance(ASN1Primitive.fromByteArray(certDer))
        val tbs = ASN1Sequence.getInstance(certificate.getObjectAt(0).toASN1Primitive())
        val index = if (tbs.getObjectAt(0) is ASN1TaggedObject) 1 else 0
        return tbs.getObjectAt(index + 2) to tbs.getObjectAt(index)
    }

    private fun attribute(oid: String, value: ASN1Encodable): DERSequence {
        return DERSequence(arrayOf(ASN1ObjectIdentifier(oid), DERSet(value)))
    }

    private fun algorithm(oid: String): DERSequence {
        return DERSequence(arrayOf(ASN1ObjectIdentifier(oid), DERNull.INSTANCE))
    }

    private fun positive(bytes: ByteArray): java.math.BigInteger {
        val body = if (bytes.isNotEmpty() && bytes[0] < 0) byteArrayOf(0) + bytes else bytes
        return java.math.BigInteger(body)
    }

    private fun randomNonce(): ByteArray {
        val bytes = ByteArray(8)
        SecureRandom().nextBytes(bytes)
        return bytes
    }
}

internal class AttributeSet(
    val attributes: DERSet,
    val digestBase64: String,
)
