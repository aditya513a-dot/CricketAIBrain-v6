package com.cricketai.brain.coach

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Production [CoachTransport] backed by OkHttp. Timeouts default to the coach
 * contract (3 s connect, 5 s read) and can be overridden per call.
 */
class OkHttpTransport : CoachTransport {

    private val baseClient = OkHttpClient.Builder()
        .connectTimeout(CoachConfig.CONNECT_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(CoachConfig.READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .build()

    override fun post(
        url: String,
        body: String,
        headers: Map<String, String>,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): String? {
        val client = baseClient.newBuilder()
            .connectTimeout(connectTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .build()

        val mediaType = "application/json; charset=utf-8".toMediaType()
        val requestBody = body.toRequestBody(mediaType)
        val builder = Request.Builder().url(url).post(requestBody)
        headers.forEach { (k, v) -> builder.addHeader(k, v) }

        return try {
            client.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.string()
            }
        } catch (t: Throwable) {
            null
        }
    }
}