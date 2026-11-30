package com.rs.ca2.sdk

import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Tham số máy chủ và tài khoản CA2 RS do app chủ truyền vào.
 * `spId` và `spPassword` không có giá trị mặc định trong SDK.
 * App chủ phải cho phép HTTP rõ tới đúng máy chủ của [tsaUrl].
 */
class Ca2Config(
    val spId: String,
    val spPassword: String,
    val registrationBaseUrl: String = DEFAULT_REGISTRATION_BASE_URL,
    val signCoreBaseUrl: String = DEFAULT_SIGN_CORE_BASE_URL,
    val rmsBaseUrl: String = DEFAULT_RMS_BASE_URL,
    val tsaUrl: String = DEFAULT_TSA_URL,
    val connectTimeoutSeconds: Long = 30,
    val readTimeoutSeconds: Long = 60,
    val writeTimeoutSeconds: Long = 120,
) {
    init {
        require(spId.isNotBlank()) { "spId không được trống" }
        require(spPassword.isNotBlank()) { "spPassword không được trống" }
        require(connectTimeoutSeconds > 0) { "connectTimeoutSeconds phải lớn hơn 0" }
        require(readTimeoutSeconds > 0) { "readTimeoutSeconds phải lớn hơn 0" }
        require(writeTimeoutSeconds > 0) { "writeTimeoutSeconds phải lớn hơn 0" }
        listOf(registrationBaseUrl, signCoreBaseUrl, rmsBaseUrl, tsaUrl).forEach { url ->
            url.toHttpUrl()
        }
    }

    fun registrationUrl(path: String, query: Map<String, String> = emptyMap()): String {
        return Ca2Urls.withQuery(Ca2Urls.join(registrationBaseUrl, path), query)
    }

    fun signCoreUrl(action: String, query: Map<String, String> = emptyMap()): String {
        return Ca2Urls.withQuery(Ca2Urls.join(signCoreBaseUrl, action), query)
    }

    fun rmsUrl(path: String): String {
        return Ca2Urls.join(rmsBaseUrl, path)
    }

    override fun toString(): String {
        return "Ca2Config(spId=$spId, spPassword=***, " +
            "registrationBaseUrl=$registrationBaseUrl, signCoreBaseUrl=$signCoreBaseUrl, " +
            "rmsBaseUrl=$rmsBaseUrl, tsaUrl=$tsaUrl)"
    }

    companion object {
        const val DEFAULT_REGISTRATION_BASE_URL = "https://apidkmobilesign.nacencomm.vn/api/data/"
        const val DEFAULT_SIGN_CORE_BASE_URL = "https://apisign.nacencomm.vn/api/APISigncore/"
        const val DEFAULT_RMS_BASE_URL = "https://rmsca2.nacencomm.vn"
        const val DEFAULT_TSA_URL = "http://tsa.cavn.vn/get.aspx"
    }
}

internal object Ca2Urls {
    fun join(base: String, path: String): String {
        if (path.isBlank()) return base.trim()
        val root = base.trim()
        val suffix = path.trim().removePrefix("/")
        return if (root.endsWith("/")) root + suffix else "$root/$suffix"
    }

    fun withQuery(url: String, query: Map<String, String>): String {
        if (query.isEmpty()) return url
        val builder = url.toHttpUrl().newBuilder()
        query.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build().toString()
    }
}
