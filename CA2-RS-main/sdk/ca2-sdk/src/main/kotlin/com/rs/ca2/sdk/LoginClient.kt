package com.rs.ca2.sdk

/**
 * Đăng nhập bằng PIN đã đặt lúc đăng ký.
 * Mở app: [checkDevice], rồi [hasPin]. Người dùng nhập PIN thì [login]
 * tự kiểm tra thiết bị lại trước khi gọi `Dangnhap`.
 *
 * Cả ba API là `POST`, body `{}`. Mã trả về là số JSON, cùng cách app so sánh:
 * `Kiemtrathietbi` chỉ nhận số lớn hơn 0, `Kiemtramapin` chỉ nhận đúng số `1`,
 * `Dangnhap` thành công khi số lớn hơn `1`.
 */
class LoginClient(
    private val http: Ca2HttpClient,
) {
    fun checkDevice(deviceId: String): DeviceCheck {
        requireText(deviceId, "Chưa có mã thiết bị")
        val url = http.config.signCoreUrl("Kiemtrathietbi", mapOf("device_id" to deviceId))
        val code = jsonNumber(http.postEmptyJson(url))
        return if (code != null && code > 0L) {
            DeviceCheck(idcts = code.toString())
        } else {
            DeviceCheck(idcts = null)
        }
    }

    fun hasPin(deviceId: String, idcts: String): Boolean {
        requireText(deviceId, "Chưa có mã thiết bị")
        requireText(idcts, "Chưa có mã kích hoạt")
        val url = http.config.signCoreUrl(
            "Kiemtramapin",
            mapOf("DeviceID" to deviceId, "idcts" to idcts),
        )
        return jsonNumber(http.postEmptyJson(url)) == 1L
    }

    fun login(deviceId: String, pin: String): LoginSession {
        if (pin.isEmpty()) {
            throw Ca2Exception.Business("pin", "Vui lòng nhập mã PIN")
        }
        val device = checkDevice(deviceId)
        val idcts = device.idcts
            ?: throw Ca2Exception.Business("session", "Thiết bị chưa được kích hoạt")
        val url = http.config.signCoreUrl(
            "Dangnhap",
            mapOf(
                "idcts" to idcts,
                "device_id" to deviceId,
                "pincode" to pin,
            ),
        )
        val code = jsonNumber(http.postEmptyJson(url))
            ?: throw Ca2Exception.Business("login", "Có lỗi xảy ra. Vui lòng thử lại!")
        Ca2Exception.fromLoginCode(code)?.let { throw it }
        return LoginSession(idcts = idcts, deviceId = deviceId, code = code)
    }

    private fun requireText(value: String, message: String) {
        if (value.isBlank()) throw Ca2Exception.Business("session", message)
    }

    private fun jsonNumber(body: String): Long? {
        val value = try {
            JsonText.parse(body.trim())
        } catch (error: IllegalArgumentException) {
            throw Ca2Exception.Business("login", "Có lỗi xảy ra. Vui lòng thử lại!")
        }
        return when (value) {
            is Long -> value
            is Double -> if (value % 1.0 == 0.0) value.toLong() else null
            else -> null
        }
    }
}

data class DeviceCheck(
    val idcts: String?,
)

data class LoginSession(
    val idcts: String,
    val deviceId: String,
    val code: Long,
)
