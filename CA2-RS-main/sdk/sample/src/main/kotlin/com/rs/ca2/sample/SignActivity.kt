package com.rs.ca2.sample

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.widget.EditText
import android.widget.TextView
import com.rs.ca2.sdk.AndroidSignNotice
import com.rs.ca2.sdk.Ca2HashSigner
import com.rs.ca2.sdk.SignNotifier
import java.io.File
import java.util.concurrent.Executors

class SignActivity : Activity() {
    private val io = Executors.newCachedThreadPool()
    private lateinit var form: Form
    private lateinit var status: TextView
    private var pdf: ByteArray? = null
    private var notifier: SignNotifier? = null
    private var signing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as SampleApp
        if (app.http == null || app.idcts.isBlank() || app.deviceId.isBlank()) {
            setContentView(TextView(this).apply {
                text = "Hãy hoàn tất đăng ký trước khi ký."
                val pad = (16 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, pad)
            })
            return
        }
        form = Form(this)
        setContentView(form.root)
        status = form.note("Chọn một PDF. Thông báo hiện khi app đang mở và file đã ghi xong.")
        form.field("userId", "CCCD hoặc mã số thuế", app.userId)
        form.field("fallbackUserId", "Mã dự phòng")
        form.field("serial", "Serial chứng thư")
        form.field("page", "Trang", "1")
        form.field("fcm", "Token FCM", app.fcmToken)
        form.button("Chọn PDF") { pickPdf() }
        form.button("Ký PDF") { ensureNotificationPermission() }
        form.heading("Push trong lúc ký")
        form.note("Chỉ được xử lý khi phiên ký đang mở. Không có phiên thì SDK bỏ qua.")
        form.field("pushCode", "data.code")
        form.button("Đưa push vào SDK") { deliverPush() }
        form.field("pin", "PIN", password = true)
        form.button("Gửi PIN") { submitPin(form.raw("pin")) }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PDF || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        pdf = contentResolver.openInputStream(uri)?.use { it.readBytes() }
        show(if (pdf == null) "Không đọc được PDF." else "Đã chọn PDF.")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_NOTIFY) return
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        if (granted) startSign() else show("Cần quyền thông báo để hiện khi ký xong.")
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    private fun ensureNotificationPermission() {
        if (signing) return
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFY)
            return
        }
        startSign()
    }

    private fun startSign() {
        val app = application as SampleApp
        val http = app.http ?: return
        val file = pdf
        if (file == null) {
            show("Chưa chọn PDF.")
            return
        }
        val values = form.snapshot()
        val page = values.getValue("page").toIntOrNull() ?: 1
        val notices = AndroidSignNotice(this)
        val current = SignNotifier(
            http,
            notices,
            onPinRequired = { code -> runOnUiThread { askPin(code) } },
            onSigned = { transactionId ->
                runOnUiThread {
                    status.text = "Ký CA2 RS thành công\n$transactionId"
                }
            },
        )
        notifier = current
        signing = true
        current.begin(app.deviceId, app.idcts)
        show("Đang ký. Có thể đưa push vào phiên này.")
        io.execute {
            try {
                current.setPushToken(values.getValue("fcm"), app.deviceId)
                val font = assets.open("fonts/Roboto-Regular.ttf").use { it.readBytes() }
                val signed = Ca2HashSigner(http).sign(
                    pdf = file,
                    userId = values.getValue("userId"),
                    serialNumber = values.getValue("serial"),
                    pageNumber = page,
                    rect = null,
                    fontBytes = font,
                    fallbackUserId = values.getValue("fallbackUserId"),
                    onStatus = { message -> show(message) },
                    shouldStop = { isDestroyed },
                    notifier = current,
                )
                val dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: filesDir
                val output = File(dir, "${signed.transactionId}.pdf")
                output.writeBytes(signed.pdf)
                show("Ký CA2 RS thành công\n${signed.transactionId}\n${output.absolutePath}")
            } catch (error: Throwable) {
                current.end()
                show(error.message ?: "Ký không thành công")
            } finally {
                signing = false
            }
        }
    }

    private fun deliverPush() {
        val handled = notifier?.onPush(mapOf("code" to form.text("pushCode"))) == true
        if (!handled) show("SDK bỏ qua push vì chưa có phiên ký.")
    }

    private fun askPin(code: String) {
        val input = EditText(this).apply { hint = "PIN" }
        AlertDialog.Builder(this)
            .setTitle("Nhập PIN")
            .setMessage("Mã yêu cầu $code")
            .setView(input)
            .setPositiveButton("Xác nhận") { _, _ -> submitPin(input.text?.toString().orEmpty()) }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun submitPin(pin: String) {
        val current = notifier
        if (current == null) {
            show("Chưa có phiên ký.")
            return
        }
        io.execute {
            try {
                current.submitPin(pin)
                show("PIN đã gửi. Đang chờ chữ ký.")
            } catch (error: Throwable) {
                show(error.message ?: "PIN không thành công")
            }
        }
    }

    private fun pickPdf() {
        startActivityForResult(
            Intent(Intent.ACTION_GET_CONTENT).setType("application/pdf").addCategory(Intent.CATEGORY_OPENABLE),
            REQUEST_PDF,
        )
    }

    private fun show(message: String) {
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            status.text = message
        }
    }

    companion object {
        private const val REQUEST_PDF = 3
        private const val REQUEST_NOTIFY = 4
    }
}
