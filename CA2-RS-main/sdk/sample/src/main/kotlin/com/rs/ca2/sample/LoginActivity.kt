package com.rs.ca2.sample

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.TextView
import com.rs.ca2.sdk.LoginClient
import java.util.concurrent.Executors

class LoginActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var form: Form
    private lateinit var status: TextView
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        form = Form(this)
        setContentView(form.root)
        status = form.note("Kiểm tra thiết bị, rồi đăng nhập bằng PIN đã đặt lúc đăng ký.")
        form.field("spId", "sp_id")
        form.field("spPassword", "sp_password", password = true)
        form.field("deviceId", "Mã thiết bị", androidId())
        form.button("Kiểm tra thiết bị") { checkDevice() }
        form.button("Kiểm tra đã có PIN") { checkPin() }
        form.field("pin", "PIN", password = true)
        form.button("Đăng nhập") { login() }
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    private fun checkDevice() {
        runSdk { values, login ->
            val device = login.checkDevice(values.getValue("deviceId"))
            val idcts = device.idcts
            if (idcts == null) {
                show("Thiết bị chưa được kích hoạt.")
            } else {
                (application as SampleApp).idcts = idcts
                (application as SampleApp).deviceId = values.getValue("deviceId")
                show("Máy đã gắn mã kích hoạt $idcts.")
            }
        }
    }

    private fun checkPin() {
        runSdk { values, login ->
            val app = application as SampleApp
            val idcts = app.idcts
            val ready = login.hasPin(values.getValue("deviceId"), idcts)
            show(if (ready) "Đã có PIN. Hãy đăng nhập." else "Chưa có PIN. Hãy đặt PIN ở màn đăng ký.")
        }
    }

    private fun login() {
        val pin = form.raw("pin")
        runSdk { values, login ->
            val session = login.login(values.getValue("deviceId"), pin)
            val app = application as SampleApp
            app.idcts = session.idcts
            app.deviceId = session.deviceId
            show("Đã đăng nhập. Mã kích hoạt ${session.idcts}.") {
                startActivity(Intent(this, SignActivity::class.java))
            }
        }
    }

    private fun runSdk(action: (Map<String, String>, LoginClient) -> Unit) {
        if (busy) return
        val values = form.snapshot()
        val password = form.raw("spPassword")
        val app = application as SampleApp
        try {
            val current = app.http
            if (current == null || current.config.spId != values.getValue("spId") || current.config.spPassword != password) {
                app.connect(values.getValue("spId"), password)
            }
        } catch (error: RuntimeException) {
            show(error.message ?: "Thiếu sp_id hoặc sp_password")
            return
        }
        val login = app.login ?: return
        busy = true
        show("Đang gọi máy chủ...")
        io.execute {
            try {
                action(values, login)
            } catch (error: Throwable) {
                show(error.message ?: "Lỗi")
            } finally {
                busy = false
            }
        }
    }

    private fun show(message: String, then: () -> Unit = {}) {
        runOnUiThread {
            status.text = message
            form.scrollToTop()
            then()
        }
    }

    private fun androidId(): String {
        return Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
    }
}
