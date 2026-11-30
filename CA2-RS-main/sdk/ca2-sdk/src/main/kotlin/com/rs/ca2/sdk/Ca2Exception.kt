package com.rs.ca2.sdk

/**
 * Lỗi mạng, HTTP, hoặc mã nghiệp vụ trả về từ máy chủ CA2 RS.
 */
sealed class Ca2Exception(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {

    class Network(
        message: String,
        cause: Throwable,
    ) : Ca2Exception(message, cause)

    class Http(
        val statusCode: Int,
        val responseBody: String,
    ) : Ca2Exception("Máy chủ trả HTTP $statusCode")

    class Business(
        val code: String,
        message: String,
    ) : Ca2Exception(message)

    companion object {
        /**
         * `Ky_Mobilesign` trả `1` khi PIN đúng. `null` nghĩa là tiếp tục chờ chữ ký.
         * `-2` mã không hợp lệ, `-3` sai PIN, `-4` hủy yêu cầu.
         */
        fun fromMobilesignCode(code: Int): Business? = when (code) {
            1 -> null
            -2 -> Business("-2", "Mã không hợp lệ")
            -3 -> Business("-3", "Sai PIN")
            -4 -> Business("-4", "Hủy yêu cầu")
            else -> Business(code.toString(), "Ky_Mobilesign trả mã $code")
        }

        /** `DKMobilesign`: mã dương là `idcts`. */
        fun fromRegistrationCode(code: Int): Business? = when {
            code > 0 -> null
            code == -1000 -> Business("-1000", "Mã nhân viên không hợp lệ hoặc không tồn tại. Vui lòng kiểm tra lại.")
            code == -1001 -> Business("-1001", "Số CCCD đã được đăng ký trên thiết bị khác.")
            code == -1002 -> Business("-1002", "Email hoặc số điện thoại đã được sử dụng.")
            else -> Business(code.toString(), "Lỗi do đăng ký DKMobilesign")
        }

        /** `Ketnoithietbi_mobilesign` và `Kichhoatthietbi`: `1` là thành công. */
        fun fromActivationCode(code: String): Business? = when (code) {
            "1" -> null
            "0" -> Business("0", "Kết nối thiết bị không thành công!")
            "-1" -> Business("-1", "Có lỗi khi kiểm tra thiết bị tồn tại")
            "-2" -> Business("-2", "Thiết bị đã tồn tại trong hệ thống")
            "-3" -> Business("-3", "Có lỗi khi kiểm tra mã kích hoạt")
            "-4" -> Business("-4", "Mã kích hoạt đã tồn tại")
            "-5" -> Business("-5", "Mã kích hoạt không hợp lệ")
            "-6" -> Business("-6", "Có lỗi xảy ra. Vui lòng thử lại")
            "-7" -> Business("-7", "Mã kích hoạt chưa được thẩm định")
            else -> Business(code, "Mã kích hoạt chưa được thẩm định")
        }

        /**
         * `Dangnhap`: mã lớn hơn `1` là vào được app. `1` không được tính là thành công.
         * `-2` sai PIN. `-4` và `-5` là tài khoản hoặc mã kích hoạt bị khóa.
         */
        fun fromLoginCode(code: Long): Business? = when {
            code > 1L -> null
            code == 0L -> Business("0", "Đăng nhập không thành công!")
            code == -1L -> Business("-1", "Có lỗi khi đăng nhập!")
            code == -2L -> Business("-2", "Mã PIN không chính xác!")
            code == -3L -> Business("-3", "Tài khoản không tồn tại!")
            code == -4L -> Business("-4", "Tài khoản không hợp lệ hoặc không còn hoạt động!")
            code == -5L -> Business("-5", "Mã kích hoạt chưa được thẩm định!")
            code == -6L -> Business("-6", "Mã kích hoạt chưa được thẩm định!")
            else -> Business(code.toString(), "Có lỗi xảy ra. Vui lòng thử lại!")
        }

        /** `thietlapmapin`: `1` là thành công. */
        fun fromPinSetupCode(code: String): Business? = when (code) {
            "1" -> null
            "0" -> Business("0", "Thiết lập mã PIN không thành công")
            "-1" -> Business("-1", "Có lỗi xảy ra khi thiết lập mã PIN")
            else -> Business(code, "Có lỗi xảy ra. Vui lòng thử lại")
        }
    }
}
