package com.rs.ca2.sample

import android.app.Application
import com.rs.ca2.sdk.Ca2Config
import com.rs.ca2.sdk.Ca2HttpClient
import com.rs.ca2.sdk.LoginClient
import com.rs.ca2.sdk.RegistrationClient

class SampleApp : Application() {
    var http: Ca2HttpClient? = null
        private set
    var registration: RegistrationClient? = null
        private set
    var login: LoginClient? = null
        private set

    var idcts: String = ""
    var deviceId: String = ""
    var userId: String = ""
    var fcmToken: String = ""

    fun connect(spId: String, spPassword: String) {
        val client = Ca2HttpClient(
            Ca2Config(spId = spId.trim(), spPassword = spPassword),
        )
        http = client
        registration = RegistrationClient(client)
        login = LoginClient(client)
    }
}
