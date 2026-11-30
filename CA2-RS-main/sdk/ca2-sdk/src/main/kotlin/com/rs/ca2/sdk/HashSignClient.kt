package com.rs.ca2.sdk

import java.util.concurrent.ThreadLocalRandom

/**
 * Ký file local trên máy: tự băm PDF, gửi hash, rồi hỏi `/api/data/status`
 * cho đến khi có `signature_value`. Hash gửi đi chưa gồm dấu thời gian.
 * Hash từ nguồn khác không đi qua lớp này; xem [ExternalHashConfirmation].
 */
class HashSignClient(
    private val http: Ca2HttpClient,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val randomSuffix: () -> Int = { ThreadLocalRandom.current().nextInt(1_000_000) },
) {
    fun getCertificate(userId: String, serialNumber: String, fallbackUserId: String = ""): Ca2Certificate {
        val serial = normalizeSerial(serialNumber)
        if (serial.isEmpty()) {
            throw Ca2Exception.Business("cert", "Tài khoản chưa có serial chứng thư đã kích hoạt.")
        }
        val userIds = listOf(userId.trim(), fallbackUserId.trim()).filter { it.isNotEmpty() }.distinct()
        if (userIds.isEmpty()) {
            throw Ca2Exception.Business("cert", "Tài khoản chưa có CCCD hoặc mã số thuế đã đăng ký trên CA2 RS.")
        }
        var lastMessage = "Không có dữ liệu trong hệ thống"
        userIds.forEach { currentUserId ->
            val body = post(
                "/rssp/v2/neac/get_certificate",
                linkedMapOf(
                    "sp_id" to http.config.spId,
                    "sp_password" to http.config.spPassword,
                    "user_id" to currentUserId,
                    "serial_number" to serial,
                    "transaction_id" to "",
                ),
            )
            val list = ((body["data"] as? Map<*, *>)?.get("user_certificates") as? List<*>).orEmpty()
            val match = list.firstOrNull { item ->
                normalizeSerial((item as? Map<*, *>)?.get("serial_number")?.toString()) == serial
            } ?: list.singleOrNull()
            val cert = match as? Map<*, *>
            val certData = cert?.get("cert_data")?.toString().orEmpty()
            val certSerial = normalizeSerial(cert?.get("serial_number")?.toString())
            if (body["status_code"].asInt() == 200 && certData.isNotEmpty() && certSerial == serial) {
                return certificateFrom(cert!!, serial)
            }
            body["message"]?.toString()?.takeIf { it.isNotEmpty() }?.let { lastMessage = it }
        }
        throw Ca2Exception.Business(
            "cert",
            "$lastMessage. Số đã gửi không có chứng thư serial $serial trên CA2 RS.",
        )
    }

    /**
     * Chỉ dùng khi hash do chính máy tạo từ file local.
     * Hỏi `/api/data/status` mỗi 3 giây, tối đa 3 phút.
     */
    fun signAndWait(request: HashSignRequest, onStatus: (String) -> Unit = {}): RemoteSignature {
        val transactionId = "CA2${clock()}${randomSuffix().toString().padStart(6, '0')}"
        val signBody = post(
            "/api/data/sign",
            linkedMapOf(
                "sp_id" to http.config.spId,
                "sp_password" to http.config.spPassword,
                "user_id" to request.userId,
                "sign_files" to listOf(
                    linkedMapOf(
                        "data_to_be_signed" to request.digestValue,
                        "doc_id" to "DOC_${transactionId.takeLast(12)}",
                        "file_type" to "pdf",
                        "sign_type" to "hash",
                    ),
                ),
                "transaction_id" to transactionId,
                "serial_number" to normalizeSerial(request.serialNumber),
                "time_stamp" to "",
                "urlWebhook" to "",
            ),
        )
        signatureFrom(signBody)?.let { return RemoteSignature(it, transactionId) }
        if (!isPending(signBody)) {
            throw Ca2Exception.Business("sign", failureMessage(signBody).ifEmpty {
                signBody["message"]?.toString().orEmpty().ifEmpty { "CA2 RS không nhận yêu cầu ký." }
            })
        }
        onStatus("Đang chờ xác thực PIN.\nMã giao dịch: $transactionId")
        val started = clock()
        while (clock() - started < POLL_TIMEOUT_MS) {
            if (request.shouldStop()) throw Ca2Exception.Business("sign", "Đã dừng yêu cầu ký.")
            sleep(POLL_INTERVAL_MS)
            val statusBody = post(
                "/api/data/status",
                linkedMapOf(
                    "sp_id" to http.config.spId,
                    "sp_password" to http.config.spPassword,
                    "user_id" to request.userId,
                    "transaction_id" to transactionId,
                ),
            )
            signatureFrom(statusBody)?.let { return RemoteSignature(it, transactionId) }
            if (!isPending(statusBody)) {
                throw Ca2Exception.Business("sign", failureMessage(statusBody).ifEmpty {
                    statusBody["message"]?.toString().orEmpty().ifEmpty { "Ký CA2 RS thất bại." }
                })
            }
            val waiting = if (request.pinVerified()) {
                "Đã xác thực PIN. Đang chờ chữ ký."
            } else {
                "Đang chờ xác thực PIN."
            }
            onStatus("$waiting\nMã giao dịch: $transactionId")
        }
        throw Ca2Exception.Business("sign", "Hết thời gian chờ xác nhận ký.")
    }

    private fun post(path: String, body: Map<String, Any?>): Map<String, Any?> {
        val url = http.config.rmsUrl(path)
        val json = JsonText.encode(body)
        return try {
            parseObject(http.postJson(url, json))
        } catch (error: Ca2Exception.Http) {
            val parsed = tryParseObject(error.responseBody)
            if (parsed?.containsKey("status_code") != true) {
                throw Ca2Exception.Business(
                    error.statusCode.toString(),
                    "Máy chủ ký trả HTTP ${error.statusCode}",
                )
            }
            parsed
        }
    }

    companion object {
        const val POLL_INTERVAL_MS = 3_000L
        const val POLL_TIMEOUT_MS = 180_000L

        fun normalizeSerial(value: String?): String {
            return value.orEmpty().replace(Regex("[^0-9a-fA-F]"), "").uppercase()
        }

        private fun certificateFrom(cert: Map<*, *>, serial: String): Ca2Certificate {
            val chain = cert["chain_data"] as? Map<*, *>
            val seen = linkedSetOf<String>()
            val certificates = listOf(cert["cert_data"], chain?.get("ca_cert"), chain?.get("root_cert"))
                .mapNotNull { it?.toString()?.takeIf { value -> value.isNotBlank() } }
                .filter { value ->
                    val key = value.replace(Regex("\\s+"), "")
                    seen.add(key)
                }
            return Ca2Certificate(
                serialNumber = serial,
                certId = cert["cert_id"]?.toString().orEmpty(),
                certificates = certificates,
            )
        }

        private fun signatureFrom(body: Map<String, Any?>): String? {
            val data = body["data"] as? Map<*, *> ?: return null
            val list = data["signatures"] ?: data["sign_files"] ?: data["signed_files"]
            val first = when (list) {
                is List<*> -> list.firstOrNull()
                is Map<*, *> -> list
                else -> null
            }
            val raw = when (first) {
                is Map<*, *> -> first["signature_value"] ?: first["signature"]
                else -> null
            } ?: data["signature_value"]
            val signature = raw?.toString().orEmpty().replace(Regex("\\s+"), "")
            return signature.ifEmpty { null }
        }

        private fun isPending(body: Map<String, Any?>): Boolean {
            val code = body["status_code"].asInt()
            if (code == null || code == 200 || code == 102 || code == 1001 || code == 1002) return true
            return Regex("chờ|pending|processing|đang xử lý", RegexOption.IGNORE_CASE)
                .containsMatchIn(body["message"]?.toString().orEmpty())
        }

        private fun failureMessage(body: Map<String, Any?>): String {
            val message = body["message"]?.toString().orEmpty()
            if (Regex("từ chối|tu choi|reject|hết hạn|het han|expir|không hợp lệ|khong hop le|thất bại|that bai", RegexOption.IGNORE_CASE)
                    .containsMatchIn(message)
            ) {
                return message
            }
            val code = body["status_code"].asInt()
            if (code != null && code in listOf(400, 401, 403, 404, 500)) {
                return message.ifEmpty { "Ký CA2 RS thất bại." }
            }
            return ""
        }

        private fun parseObject(text: String): Map<String, Any?> {
            val parsed = tryParseObject(text)
            return parsed ?: emptyMap()
        }

        private fun tryParseObject(text: String): Map<String, Any?>? {
            if (text.isBlank()) return emptyMap()
            return try {
                @Suppress("UNCHECKED_CAST")
                JsonText.parse(text) as? Map<String, Any?>
            } catch (error: IllegalArgumentException) {
                null
            }
        }

        private fun Any?.asInt(): Int? = when (this) {
            null -> null
            is Int -> this
            is Long -> this.toInt()
            is Double -> this.toInt()
            is String -> this.toDoubleOrNull()?.toInt()
            else -> null
        }
    }
}

data class Ca2Certificate(
    val serialNumber: String,
    val certId: String,
    val certificates: List<String>,
)

data class HashSignRequest(
    val userId: String,
    val serialNumber: String,
    val digestValue: String,
    val shouldStop: () -> Boolean = { false },
    val pinVerified: () -> Boolean = { false },
)

data class RemoteSignature(
    val signature: String,
    val transactionId: String,
)
