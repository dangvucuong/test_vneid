package com.rs.ca2.sample

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.Spinner
import com.rs.ca2.sdk.EkycSubmission
import com.rs.ca2.sdk.IdPhotoSide
import com.rs.ca2.sdk.MrzScan
import com.rs.ca2.sdk.RegistrationClient
import com.rs.ca2.sdk.RegistrationProfile
import com.rs.ca2.sdk.ServicePackage
import java.util.concurrent.Executors

class RegisterActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var form: Form
    private lateinit var status: android.widget.TextView
    private lateinit var packages: Spinner
    private lateinit var validCard: CheckBox
    private lateinit var faceMatch: CheckBox
    private lateinit var verifyId: CheckBox
    private var front: ByteArray? = null
    private var back: ByteArray? = null
    private var frontType = "image/png"
    private var backType = "image/png"
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        form = Form(this)
        setContentView(form.root)
        status = form.note("Đăng ký trên máy này, rồi chuyển sang ký một PDF.")
        form.heading("Tài khoản CA2 RS")
        form.field("spId", "sp_id")
        form.field("spPassword", "sp_password", password = true)
        form.button("Máy đã có PIN, đăng nhập") {
            startActivity(Intent(this, LoginActivity::class.java))
        }
        form.field("keyxt", "Khóa danh sách gói")
        form.button("Lấy danh sách gói") { loadPackages() }
        packages = Spinner(this)
        form.addView(packages)
        form.heading("Hồ sơ")
        form.field("fullName", "Họ tên")
        form.field("address", "Địa chỉ")
        form.field("city", "Tỉnh thành")
        form.field("phone", "Điện thoại")
        form.field("email", "Email")
        form.field("citizenId", "CCCD")
        form.field("issuePlace", "Nơi cấp")
        form.field("issueDate", "Ngày cấp")
        form.field("employeeCode", "Mã nhân viên")
        form.field("packageCode", "Mã gói")
        form.field("deviceName", "Tên máy", Build.MODEL ?: "Android")
        form.field("deviceType", "Loại máy", "Android")
        form.field("os", "Hệ điều hành", "Android")
        form.field("osVersion", "Phiên bản", Build.VERSION.RELEASE ?: "")
        form.field("deviceId", "Mã thiết bị", androidId())
        form.button("Gửi hồ sơ") { submitProfile() }
        form.heading("Ảnh giấy tờ")
        form.button("Chọn mặt trước") { pick(REQUEST_FRONT) }
        form.button("Chọn mặt sau") { pick(REQUEST_BACK) }
        form.button("Gửi ảnh") { uploadPhotos() }
        form.heading("MRZ")
        form.field("docNo", "Số giấy tờ")
        form.field("dob", "Ngày sinh")
        form.field("doe", "Ngày hết hạn")
        form.button("Gửi MRZ") { submitMrz() }
        form.heading("eKYC")
        form.note("Dán JSON từ SDK quét thẻ. App mẫu không tự quét CCCD.")
        form.field("mrzJson", "MRZ JSON", lines = 3)
        form.field("cardJson", "Card_info JSON", lines = 3)
        form.field("nfcJson", "NFC_read JSON", lines = 3)
        validCard = form.check("Thẻ hợp lệ")
        faceMatch = form.check("Khớp khuôn mặt")
        verifyId = form.check("Đối chiếu giấy tờ")
        form.button("Gửi eKYC") { submitEkyc() }
        form.heading("Kích hoạt máy")
        form.field("fcm", "Token FCM")
        form.button("Gắn máy") { bindDevice() }
        form.field("otpPush", "OTP trong thông báo")
        form.field("otpEntered", "OTP nhập")
        form.button("Gửi lại OTP") { resendOtp() }
        form.button("Kích hoạt") { confirmOtp() }
        form.field("pin", "PIN", password = true)
        form.button("Đặt PIN") { setPin() }
        form.button("Gửi token và sang ký PDF") { finishRegistration() }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
        val type = contentResolver.getType(uri) ?: "image/png"
        when (requestCode) {
            REQUEST_FRONT -> {
                front = bytes
                frontType = type
                show("Đã chọn mặt trước.")
            }
            REQUEST_BACK -> {
                back = bytes
                backType = type
                show("Đã chọn mặt sau.")
            }
        }
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    private fun loadPackages() {
        runSdk { values, registration ->
            val list = registration.listServicePackages(values.getValue("keyxt"))
            show("Có ${list.size} gói.") { showPackages(list) }
        }
    }

    private fun showPackages(list: List<ServicePackage>) {
        val labels = list.map { "${it.code} — ${it.name}" }
        packages.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        packages.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                form.set("packageCode", list[position].code)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        if (list.isNotEmpty()) form.set("packageCode", list.first().code)
    }

    private fun submitProfile() {
        runSdk { values, registration ->
            val profile = profileFrom(values)
            val submitted = registration.submitProfile(profile)
            remember(submitted.idcts, profile.deviceId, profile.citizenId)
            show("Đã gửi hồ sơ. Mã kích hoạt ${submitted.idcts}.")
        }
    }

    private fun uploadPhotos() {
        val frontBytes = front
        val backBytes = back
        runSdk { values, registration ->
            if (frontBytes == null || backBytes == null) error("Chưa chọn đủ hai mặt giấy tờ")
            val session = registration.result()
            val citizenId = values.getValue("citizenId")
            registration.uploadIdPhoto(citizenId, session.idcts, IdPhotoSide.FRONT, frontBytes, frontType)
            registration.uploadIdPhoto(citizenId, session.idcts, IdPhotoSide.BACK, backBytes, backType)
            show("Đã gửi ảnh giấy tờ.")
        }
    }

    private fun submitMrz() {
        runSdk { values, registration ->
            registration.submitMrz(
                values.getValue("deviceId"),
                MrzScan(values.getValue("docNo"), values.getValue("dob"), values.getValue("doe")),
            )
            show("Đã gửi MRZ.")
        }
    }

    private fun submitEkyc() {
        val valid = validCard.isChecked
        val face = faceMatch.isChecked
        val verified = verifyId.isChecked
        runSdk { values, registration ->
            val session = registration.result()
            registration.submitEkyc(
                EkycSubmission(
                    idcts = session.idcts,
                    deviceId = session.deviceId,
                    mrzJson = values.getValue("mrzJson"),
                    cardInfoJson = values.getValue("cardJson"),
                    nfcJson = values.getValue("nfcJson"),
                    isValidIdCard = valid,
                    faceMatching = face,
                    verifyId = verified,
                ),
            )
            show("Đã gửi eKYC.")
        }
    }

    private fun bindDevice() {
        runSdk { values, registration ->
            val session = registration.result()
            val token = values.getValue("fcm")
            registration.bindDevice(session.idcts, session.deviceId, token)
            sampleApp().fcmToken = token
            show("Đã gắn máy.")
        }
    }

    private fun resendOtp() {
        runSdk { values, registration ->
            registration.resendOtp(values.getValue("fcm"))
            show("Đã gửi lại OTP.")
        }
    }

    private fun confirmOtp() {
        runSdk { values, registration ->
            val session = registration.result()
            registration.confirmOtp(
                enteredOtp = values.getValue("otpEntered"),
                otpFromPush = values.getValue("otpPush"),
                idcts = session.idcts,
                deviceId = session.deviceId,
                fcmToken = values.getValue("fcm"),
            )
            show("Đã kích hoạt máy.")
        }
    }

    private fun setPin() {
        val pin = form.raw("pin")
        runSdk { _, registration ->
            val session = registration.result()
            registration.setPin(session.idcts, session.deviceId, pin)
            show("Đã đặt PIN.")
        }
    }

    private fun finishRegistration() {
        runSdk { values, registration ->
            val session = registration.updatePushToken(values.getValue("deviceId"), values.getValue("fcm"))
            remember(session.idcts, session.deviceId, values.getValue("citizenId").ifBlank { sampleApp().userId })
            sampleApp().fcmToken = values.getValue("fcm")
            show("Đã gửi token. Mở màn ký.") {
                startActivity(Intent(this, SignActivity::class.java))
            }
        }
    }

    private fun profileFrom(values: Map<String, String>): RegistrationProfile {
        return RegistrationProfile(
            fullName = values.getValue("fullName"),
            address = values.getValue("address"),
            city = values.getValue("city"),
            phone = values.getValue("phone"),
            email = values.getValue("email"),
            citizenId = values.getValue("citizenId"),
            issuePlace = values.getValue("issuePlace"),
            issueDate = values.getValue("issueDate"),
            deviceName = values.getValue("deviceName"),
            deviceType = values.getValue("deviceType"),
            os = values.getValue("os"),
            osVersion = values.getValue("osVersion"),
            deviceId = values.getValue("deviceId"),
            employeeCode = values.getValue("employeeCode"),
            packageCode = values.getValue("packageCode"),
        )
    }

    private fun remember(idcts: String, deviceId: String, userId: String) {
        val app = sampleApp()
        app.idcts = idcts
        app.deviceId = deviceId
        if (userId.isNotBlank()) app.userId = userId
    }

    private fun runSdk(action: (Map<String, String>, RegistrationClient) -> Unit) {
        if (busy) return
        val values = form.snapshot()
        val password = form.raw("spPassword")
        val app = sampleApp()
        try {
            val current = app.http
            if (current == null || current.config.spId != values.getValue("spId") || current.config.spPassword != password) {
                app.connect(values.getValue("spId"), password)
            }
        } catch (error: RuntimeException) {
            show(error.message ?: "Thiếu sp_id hoặc sp_password")
            return
        }
        val registration = app.registration ?: return
        busy = true
        show("Đang gọi máy chủ...")
        io.execute {
            try {
                action(values, registration)
            } catch (error: Throwable) {
                show(error.message ?: "Lỗi")
            } finally {
                busy = false
            }
        }
    }

    private fun sampleApp(): SampleApp = application as SampleApp

    private fun show(message: String, then: () -> Unit = {}) {
        runOnUiThread {
            status.text = message
            form.scrollToTop()
            then()
        }
    }

    private fun pick(request: Int) {
        startActivityForResult(
            Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE),
            request,
        )
    }

    private fun androidId(): String {
        return Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
    }

    companion object {
        private const val REQUEST_FRONT = 1
        private const val REQUEST_BACK = 2
    }
}
