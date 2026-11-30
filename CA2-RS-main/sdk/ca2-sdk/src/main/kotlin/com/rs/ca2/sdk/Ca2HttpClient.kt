package com.rs.ca2.sdk

import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Gọi HTTP cho các API trong phạm vi SDK.
 * APISigncore dùng [postEmptyJson] vì tham số nằm trên query và body là `{}`.
 * TSA dùng [postRaw] với `Content-Type` do app truyền, thường là `application/timestamp-query`.
 */
class Ca2HttpClient internal constructor(
    val config: Ca2Config,
    client: OkHttpClient?,
) {
    constructor(config: Ca2Config) : this(config, null)

    private val http: OkHttpClient = client ?: OkHttpClient.Builder()
        .connectTimeout(config.connectTimeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(config.readTimeoutSeconds, TimeUnit.SECONDS)
        .writeTimeout(config.writeTimeoutSeconds, TimeUnit.SECONDS)
        .build()

    fun get(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()
        return readText(request)
    }

    fun postJson(url: String, jsonBody: String): String {
        val body = jsonBody.toRequestBody(JSON)
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .post(body)
            .build()
        return readText(request)
    }

    fun postEmptyJson(url: String): String = postJson(url, "{}")

    /** POST không có body. `GetDSGoiDV_RS` của app đang gọi theo kiểu này. */
    fun postNoBody(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .post(ByteArray(0).toRequestBody(null))
            .build()
        return readText(request)
    }

    fun postRaw(
        url: String,
        contentType: String,
        payload: ByteArray,
        accept: String? = null,
    ): ByteArray {
        val body = payload.toRequestBody(contentType.toMediaType())
        val request = Request.Builder()
            .url(url)
            .post(body)
            .apply { if (accept != null) header("Accept", accept) }
            .build()
        return readBytes(request)
    }

    fun postMultipart(
        url: String,
        fieldName: String,
        fileName: String,
        bytes: ByteArray,
        contentType: String,
        fields: Map<String, String> = emptyMap(),
    ): String {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                fieldName,
                fileName,
                bytes.toRequestBody(contentType.toMediaType()),
            )
            .apply {
                fields.forEach { (name, value) -> addFormDataPart(name, value) }
            }
            .build()
        val request = Request.Builder()
            .url(url)
            .post(body)
            .build()
        return readText(request)
    }

    private fun readText(request: Request): String {
        execute(request).use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw Ca2Exception.Http(response.code, body)
            }
            return body
        }
    }

    private fun readBytes(request: Request): ByteArray {
        execute(request).use { response ->
            val bytes = response.body?.bytes() ?: ByteArray(0)
            if (!response.isSuccessful) {
                throw Ca2Exception.Http(response.code, bytes.toString(Charsets.UTF_8))
            }
            return bytes
        }
    }

    private fun execute(request: Request) = try {
        http.newCall(request).execute()
    } catch (error: IOException) {
        throw Ca2Exception.Network("Không gọi được ${request.url}", error)
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
