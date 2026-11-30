package com.rs.ca2.sdk

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build

/**
 * Nhận token FCM và sự kiện push từ app chủ trong lúc ký file local.
 * Không có phiên ký thì bỏ qua push. PDF ghi xong thì callback và thông báo
 * local "Ký CA2 RS thành công".
 */
class SignNotifier(
    private val http: Ca2HttpClient,
    private val notices: SignNotice,
    private val onPinRequired: (String) -> Unit = {},
    private val onSigned: (String) -> Unit = {},
) {
    private val confirmation = ExternalHashConfirmation(http)

    @Volatile
    var pinVerified: Boolean = false
        private set

    @Volatile
    var cancelled: Boolean = false
        private set

    var pushToken: String? = null
        private set

    private var active = false
    private var captured = false
    private var capturedCode = ""
    private var deviceId = ""
    private var idcts = ""

    fun setPushToken(token: String, deviceId: String) {
        if (token.isBlank() || deviceId.isBlank()) {
            throw Ca2Exception.Business(
                "session",
                "Chưa có mã đăng ký thông báo. Hãy mở lại app rồi thử lại.",
            )
        }
        val url = http.config.signCoreUrl(
            "CapnhatRegID",
            mapOf("device_id" to deviceId, "regid" to token),
        )
        http.postEmptyJson(url)
        pushToken = token
    }

    fun begin(deviceId: String, idcts: String) {
        if (deviceId.isBlank() || idcts.isBlank()) {
            throw Ca2Exception.Business("session", "Chưa có mã thiết bị hoặc mã kích hoạt")
        }
        this.deviceId = deviceId
        this.idcts = idcts
        active = true
        captured = false
        capturedCode = ""
        pinVerified = false
        cancelled = false
    }

    fun end() {
        active = false
        captured = false
    }

    /** @return true khi push thuộc phiên ký đang mở và SDK đã hỏi PIN. */
    fun onPush(data: Map<String, String>): Boolean {
        if (!active || captured) return false
        val code = data["code"]?.takeIf { it.isNotBlank() } ?: return false
        captured = true
        capturedCode = code
        onPinRequired(code)
        return true
    }

    fun submitPin(pin: String) {
        if (!active || capturedCode.isEmpty()) {
            throw Ca2Exception.Business("sign", "Chưa nhận được mã yêu cầu ký.")
        }
        if (pin.length < 6) {
            throw Ca2Exception.Business("pin", "Bạn chưa nhập mã PIN")
        }
        val requestCode = confirmation.resolveRequestCode(capturedCode, deviceId, idcts)
        val result = confirmation.submitMobilesign(requestCode, deviceId, idcts, pin)
        when (result) {
            1 -> pinVerified = true
            -2 -> throw Ca2Exception.Business("-2", "Mã không hợp lệ")
            -3 -> throw Ca2Exception.Business("-3", "Sai PIN")
            -4 -> {
                cancelled = true
                throw Ca2Exception.Business("-4", "Hủy yêu cầu")
            }
            else -> throw Ca2Exception.Business(result.toString(), "Xác thực PIN không thành công.")
        }
    }

    fun notifySigned(transactionId: String) {
        try {
            notices.show(SUCCESS_TEXT)
        } finally {
            onSigned(transactionId)
        }
    }

    companion object {
        const val SUCCESS_TEXT = "Ký CA2 RS thành công"
    }
}

fun interface SignNotice {
    fun show(message: String)
}

class AndroidSignNotice(context: Context) : SignNotice {
    private val appContext = context.applicationContext

    override fun show(message: String) {
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "CA2 RS", NotificationManager.IMPORTANCE_DEFAULT)
            manager.createNotificationChannel(channel)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(appContext, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(appContext)
        }
        val notification = builder
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("CA2 RS")
            .setContentText(message)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(NOTICE_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    companion object {
        const val CHANNEL_ID = "ca2_rs_sign"
        const val NOTICE_ID = 24021
    }
}
