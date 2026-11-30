package com.rs.ca2.sdk

/**
 * Hash do hệ thống khác gửi tới máy. Máy chỉ xác nhận PIN qua `Ky_Mobilesign`.
 * Kết quả `1` là xác thực thành công. Không hỏi `/api/data/status` và không ghép PDF.
 */
class ExternalHashConfirmation(
    private val http: Ca2HttpClient,
) {
    fun confirm(code: String, deviceId: String, idcts: String, pin: String): ConfirmedAuthentication {
        if (pin.length < 6) {
            throw Ca2Exception.Business("pin", "Bạn chưa nhập mã PIN")
        }
        if (deviceId.isBlank() || idcts.isBlank()) {
            throw Ca2Exception.Business("session", "Chưa có mã thiết bị hoặc mã kích hoạt")
        }
        val requestCode = resolveRequestCode(code, deviceId, idcts)
        val result = submitMobilesign(requestCode, deviceId, idcts, pin)
        failure(result)?.let { throw it }
        return ConfirmedAuthentication(code = requestCode, message = "Xác thực thành công")
    }

    internal fun resolveRequestCode(code: String, deviceId: String, idcts: String): String {
        if (code.isNotBlank() && code != "1") return code
        return pendingCode(deviceId, idcts)
    }

    internal fun submitMobilesign(code: String, deviceId: String, idcts: String, pin: String): Int {
        val url = http.config.signCoreUrl(
            "Ky_Mobilesign",
            mapOf(
                "Code" to code,
                "device_id" to deviceId,
                "IDCTS" to idcts,
                "pincode" to pin,
            ),
        )
        return apiCode(http.postEmptyJson(url))
    }

    private fun pendingCode(deviceId: String, idcts: String): String {
        val url = http.config.signCoreUrl(
            "Laydanhsachyeucauky_Mobilesign",
            mapOf("deviceid" to deviceId, "idcts" to idcts),
        )
        val items = parseList(http.postEmptyJson(url))
        val found = items.firstNotNullOfOrNull { item ->
            (item as? Map<*, *>)?.get("Code")?.toString()?.takeIf { it.isNotBlank() && it != "1" }
        }
        return found ?: throw Ca2Exception.Business("sign", "Chưa nhận được mã yêu cầu ký.")
    }

    private fun parseList(body: String): List<*> {
        var current = parseJson(body.trim()) ?: return emptyList<Any>()
        if (current is String) {
            current = parseJson(current.trim()) ?: return emptyList<Any>()
        }
        return current as? List<*> ?: emptyList<Any>()
    }

    private fun parseJson(text: String): Any? {
        return try {
            JsonText.parse(text)
        } catch (error: IllegalArgumentException) {
            null
        }
    }

    private fun apiCode(body: String): Int {
        var text = body.trim()
        repeat(2) {
            val parsed = try {
                JsonText.parse(text)
            } catch (error: IllegalArgumentException) {
                return text.toIntOrNull()
                    ?: throw Ca2Exception.Business(text, "Có lỗi xảy ra. Vui lòng thử lại")
            }
            when (parsed) {
                is String -> text = parsed.trim()
                is Long -> return parsed.toInt()
                is Double -> return parsed.toInt()
                else -> return text.toIntOrNull()
                    ?: throw Ca2Exception.Business(text, "Có lỗi xảy ra. Vui lòng thử lại")
            }
        }
        return text.toIntOrNull() ?: throw Ca2Exception.Business(text, "Có lỗi xảy ra. Vui lòng thử lại")
    }

    private fun failure(code: Int): Ca2Exception.Business? = when (code) {
        1 -> null
        0 -> Ca2Exception.Business("0", "Xác thực PIN không thành công")
        -1 -> Ca2Exception.Business("-1", "Có lỗi khi ký")
        -2 -> Ca2Exception.Business("-2", "Mã văn bản không hợp lệ")
        -3 -> Ca2Exception.Business("-3", "Mã PIN không đúng")
        -4 -> Ca2Exception.Business("-4", "Yêu cầu ký đã bị huỷ bỏ")
        else -> Ca2Exception.Business(code.toString(), "Có lỗi xảy ra. Vui lòng thử lại")
    }
}

class ConfirmedAuthentication(
    val code: String,
    val message: String,
)
