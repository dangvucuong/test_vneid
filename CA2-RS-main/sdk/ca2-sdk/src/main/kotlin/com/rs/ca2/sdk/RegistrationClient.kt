package com.rs.ca2.sdk

/**
 * Một lượt đăng ký. App chủ tự làm màn hình, máy ảnh, ô PIN và lấy token FCM.
 * Kết quả quét CCCD và khuôn mặt do SDK `api.idcheck.vn` trả về, lớp này chỉ gửi tiếp.
 *
 * Thứ tự: [listServicePackages], [submitProfile], [uploadIdPhoto], [submitMrz],
 * [submitEkyc], [bindDevice], [confirmOtp], [setPin], [updatePushToken].
 */
class RegistrationClient(
    private val http: Ca2HttpClient,
) {
    var idcts: String? = null
        private set

    var deviceId: String? = null
        private set

    fun listServicePackages(keyxt: String): List<ServicePackage> {
        requireText(keyxt, "Chưa có khóa danh sách gói")
        val url = http.config.registrationUrl("GetDSGoiDV_RS", mapOf("keyxt" to keyxt))
        val body = http.postNoBody(url)
        val parsed = parseLoosely(body)
        val items = parsed as? List<*>
            ?: throw Ca2Exception.Business("packages", "Lỗi không lấy được dữ liệu!")
        return items.mapNotNull { item ->
            val fields = item as? Map<*, *> ?: return@mapNotNull null
            val code = fields["MaGoi"]?.toString().orEmpty()
            if (code.isBlank()) return@mapNotNull null
            ServicePackage(
                code = code,
                name = fields["TenSP"]?.toString().orEmpty(),
                certificateType = fields["LoaiCTS"]?.toString().orEmpty(),
                months = fields["Thoigian"].asInt(),
                price = fields["Thanhtien"].asDouble(),
            )
        }
    }

    fun submitProfile(profile: RegistrationProfile): SubmittedRegistration {
        requireText(profile.email, "Thiếu email hoặc số điện thoại từ form. Vui lòng quay lại bước 2 để nhập lại.")
        requireText(profile.phone, "Thiếu email hoặc số điện thoại từ form. Vui lòng quay lại bước 2 để nhập lại.")
        requireText(profile.deviceId, "Chưa có mã thiết bị")
        val body = JsonText.obj(
            "HoTen" to profile.fullName,
            "DiaChi" to profile.address,
            "ThanhPho" to profile.city,
            "DienThoai" to profile.phone,
            "Email" to profile.email,
            "CCCD" to profile.citizenId,
            "Noicap" to profile.issuePlace,
            "Ngaycap" to profile.issueDate,
            "tenmay" to profile.deviceName,
            "loaimay" to profile.deviceType,
            "hedieuhanh" to profile.os,
            "phienban" to profile.osVersion,
            "soseri" to profile.deviceId,
            "TKKinhdoanh" to profile.employeeCode.trim(),
            "makd" to "",
            "MaGoiDV" to profile.packageCode,
            "contractNo" to "",
        )
        val raw = responseText(http.postJson(http.config.registrationUrl("DKMobilesign"), body))
        val parts = raw.split("|", limit = 2)
        val code = parts[0].trim().toIntOrNull()
            ?: throw Ca2Exception.Business(parts[0].trim(), "Lỗi do đăng ký DKMobilesign")
        Ca2Exception.fromRegistrationCode(code)?.let { throw it }
        val submitted = SubmittedRegistration(
            idcts = code.toString(),
            contractLink = parts.getOrElse(1) { "" },
        )
        idcts = submitted.idcts
        deviceId = profile.deviceId
        return submitted
    }

    fun uploadIdPhoto(
        citizenId: String,
        idcts: String,
        side: IdPhotoSide,
        bytes: ByteArray,
        contentType: String = "image/png",
    ): String {
        if (bytes.isEmpty()) {
            throw Ca2Exception.Business("photo", "Chưa có ảnh giấy tờ")
        }
        val url = http.config.registrationUrl(
            "upload",
            mapOf("mst" to citizenId, "idcts" to idcts, "filename" to side.fileName),
        )
        return http.postMultipart(
            url = url,
            fieldName = "photo",
            fileName = side.fileName,
            bytes = bytes,
            contentType = contentType,
            fields = mapOf("Content-Type" to contentType),
        )
    }

    fun submitMrz(deviceId: String, mrz: MrzScan): String {
        requireText(deviceId, "Chưa có mã thiết bị")
        this.deviceId = deviceId
        val url = http.config.registrationUrl("InsMrzObject", mapOf("DeviceID" to deviceId))
        val body = JsonText.obj(
            "docNo" to mrz.documentNumber,
            "dob" to mrz.dateOfBirth,
            "doe" to mrz.dateOfExpiry,
        )
        return http.postJson(url, body)
    }

    /**
     * [EkycSubmission.mrzJson], [EkycSubmission.cardInfoJson] và [EkycSubmission.nfcJson]
     * là JSON gốc từ SDK quét thẻ. App hiện bọc thêm một lần chuỗi trước khi gửi.
     */
    fun submitEkyc(submission: EkycSubmission) {
        requireText(submission.deviceId, "Chưa có mã thiết bị")
        val requestId = submission.requestId.ifBlank { requestIdFromNfc(submission.nfcJson) }
        val body = JsonText.obj(
            "IDCTS" to (submission.idcts.toLongOrNull() ?: submission.idcts),
            "DeviceID" to submission.deviceId,
            "MRZ" to quotedJson(submission.mrzJson),
            "Card_info" to quotedJson(submission.cardInfoJson),
            "NFC_read" to quotedJson(submission.nfcJson),
            "request_id" to requestId,
            "isValidIdCard" to submission.isValidIdCard,
            "faceMatching" to submission.faceMatching,
            "verifyID" to submission.verifyId,
        )
        val code = responseText(http.postJson(http.config.registrationUrl("EKYC_Object"), body))
        if (code != "1") {
            throw Ca2Exception.Business(code, "Lỗi do đăng ký EKYC")
        }
        idcts = submission.idcts
        deviceId = submission.deviceId
    }

    fun bindDevice(idcts: String, deviceId: String, fcmToken: String) {
        requireReady(idcts, deviceId, fcmToken)
        val url = http.config.signCoreUrl(
            "Ketnoithietbi_mobilesign",
            mapOf("idcts" to idcts, "regid" to fcmToken, "devid" to deviceId),
        )
        acceptActivation(http.postEmptyJson(url))
        this.idcts = idcts
        this.deviceId = deviceId
    }

    fun resendOtp(fcmToken: String): String {
        requireText(fcmToken, "Chưa có mã đăng ký thông báo. Hãy mở lại app rồi thử lại.")
        val url = http.config.signCoreUrl("ResendOTP", mapOf("regid" to fcmToken))
        return http.postEmptyJson(url)
    }

    /**
     * OTP đến trong thông báo có `key` bằng `0`, nội dung thông báo là mã.
     * App so mã người dùng nhập với mã đó, rồi gọi `Kichhoatthietbi` không gửi OTP lên query.
     */
    fun confirmOtp(
        enteredOtp: String,
        otpFromPush: String,
        idcts: String,
        deviceId: String,
        fcmToken: String,
    ) {
        if (enteredOtp.isEmpty()) {
            throw Ca2Exception.Business("otp", "Chưa nhập mã OTP")
        }
        if (enteredOtp != otpFromPush) {
            throw Ca2Exception.Business("otp", "Mã OTP không đúng.Vui lòng kiểm tra lại")
        }
        requireReady(idcts, deviceId, fcmToken)
        val url = http.config.signCoreUrl(
            "Kichhoatthietbi",
            mapOf("idcts" to idcts, "regid" to fcmToken, "devid" to deviceId),
        )
        acceptActivation(http.postEmptyJson(url))
        this.idcts = idcts
        this.deviceId = deviceId
    }

    fun setPin(idcts: String, deviceId: String, pin: String) {
        if (pin.length < 6) {
            throw Ca2Exception.Business("pin", "Vui lòng nhập mã PIN")
        }
        requireText(idcts, "Chưa có mã kích hoạt")
        requireText(deviceId, "Chưa có mã thiết bị")
        val url = http.config.signCoreUrl(
            "thietlapmapin",
            mapOf("idcts" to idcts, "device_id" to deviceId, "pincode" to pin),
        )
        val code = responseText(http.postEmptyJson(url))
        Ca2Exception.fromPinSetupCode(code)?.let { throw it }
        this.idcts = idcts
        this.deviceId = deviceId
    }

    fun updatePushToken(deviceId: String, fcmToken: String): RegistrationResult {
        requireText(deviceId, "Chưa có mã thiết bị")
        requireText(fcmToken, "Chưa có mã đăng ký thông báo. Hãy mở lại app rồi thử lại.")
        val url = http.config.signCoreUrl(
            "CapnhatRegID",
            mapOf("device_id" to deviceId, "regid" to fcmToken),
        )
        http.postEmptyJson(url)
        this.deviceId = deviceId
        return result()
    }

    fun result(): RegistrationResult {
        val currentId = idcts ?: throw Ca2Exception.Business("session", "Chưa có mã kích hoạt")
        val currentDevice = deviceId ?: throw Ca2Exception.Business("session", "Chưa có mã thiết bị")
        return RegistrationResult(idcts = currentId, deviceId = currentDevice)
    }

    private fun acceptActivation(body: String) {
        val code = responseText(body)
        Ca2Exception.fromActivationCode(code)?.let { throw it }
    }

    private fun requireReady(idcts: String, deviceId: String, fcmToken: String) {
        requireText(idcts, "Chưa có mã kích hoạt")
        requireText(deviceId, "Chưa có mã thiết bị")
        requireText(fcmToken, "Chưa có mã đăng ký thông báo. Hãy mở lại app rồi thử lại.")
    }

    private fun requireText(value: String, message: String) {
        if (value.isBlank()) throw Ca2Exception.Business("session", message)
    }

    companion object {
        private fun quotedJson(raw: String) = "\"$raw\""

        private fun requestIdFromNfc(nfcJson: String): String {
            val parsed = try {
                JsonText.parse(nfcJson)
            } catch (error: IllegalArgumentException) {
                return ""
            }
            val fields = parsed as? Map<*, *> ?: return ""
            return (fields["request_id"] ?: fields["requestId"])?.toString().orEmpty()
        }

        private fun responseText(body: String): String {
            val trimmed = body.trim()
            if (trimmed.isEmpty()) return trimmed
            return try {
                when (val value = JsonText.parse(trimmed)) {
                    is String -> value.trim()
                    is Long -> value.toString()
                    is Double -> if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
                    else -> trimmed
                }
            } catch (error: IllegalArgumentException) {
                trimmed
            }
        }

        private fun parseLoosely(body: String): Any? {
            val once = JsonText.parse(body.trim())
            if (once is String) {
                val nested = once.trim()
                if (nested.startsWith("[") || nested.startsWith("{")) {
                    return try {
                        JsonText.parse(nested)
                    } catch (error: IllegalArgumentException) {
                        once
                    }
                }
            }
            return once
        }

        private fun Any?.asInt(): Int = when (this) {
            is Int -> this
            is Long -> this.toInt()
            is Double -> this.toInt()
            is String -> this.toDoubleOrNull()?.toInt() ?: 0
            else -> 0
        }

        private fun Any?.asDouble(): Double = when (this) {
            is Double -> this
            is Long -> this.toDouble()
            is Int -> this.toDouble()
            is String -> this.toDoubleOrNull() ?: 0.0
            else -> 0.0
        }
    }
}

data class RegistrationProfile(
    val fullName: String,
    val address: String,
    val city: String,
    val phone: String,
    val email: String,
    val citizenId: String,
    val issuePlace: String,
    val issueDate: String,
    val deviceName: String,
    val deviceType: String,
    val os: String,
    val osVersion: String,
    val deviceId: String,
    val employeeCode: String,
    val packageCode: String,
)

data class ServicePackage(
    val code: String,
    val name: String,
    val certificateType: String,
    val months: Int,
    val price: Double,
)

data class SubmittedRegistration(
    val idcts: String,
    val contractLink: String,
)

data class RegistrationResult(
    val idcts: String,
    val deviceId: String,
)

enum class IdPhotoSide(val fileName: String) {
    FRONT("capture1.png"),
    BACK("capture2.png"),
}

data class MrzScan(
    val documentNumber: String,
    val dateOfBirth: String,
    val dateOfExpiry: String,
)

data class EkycSubmission(
    val idcts: String,
    val deviceId: String,
    val mrzJson: String,
    val cardInfoJson: String,
    val nfcJson: String,
    val isValidIdCard: Boolean,
    val faceMatching: Boolean,
    val verifyId: Boolean,
    val requestId: String = "",
)
