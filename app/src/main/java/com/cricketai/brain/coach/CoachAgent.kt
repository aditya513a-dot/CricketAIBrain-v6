package com.cricketai.brain.coach

import com.cricketai.brain.core.LogBuffer
import org.json.JSONArray
import org.json.JSONObject

interface CoachTransport {
    fun post(
        url: String,
        body: String,
        headers: Map<String, String>,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): String?
}

class CoachAgent(
    private val transport: CoachTransport,
    private val keyProvider: () -> String?,
    private val endpointUrl: String = CoachConfig.ENDPOINT_URL,
    private val modelName: String = CoachConfig.MODEL_NAME,
    private val connectTimeoutMs: Int = CoachConfig.CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = CoachConfig.READ_TIMEOUT_MS
) {

    private val TAG = "CoachAgent"

    fun fetch(request: CoachRequest): String? {
        val key = keyProvider()
        if (key.isNullOrBlank()) {
            LogBuffer.w(TAG, "coach key missing; skipping call")
            return null
        }
        val prompt = PromptBuilder.build(request)
        val body = buildRequestBody(prompt)
        val headers = mapOf(
            "Authorization" to "Bearer $key",
            "Content-Type" to "application/json"
        )
        return try {
            transport.post(endpointUrl, body, headers, connectTimeoutMs, readTimeoutMs)
        } catch (t: Throwable) {
            LogBuffer.e(TAG, "coach HTTP failed", t)
            null
        }
    }

    fun buildRequestBody(prompt: String): String {
        val json = JSONObject()
        json.put("model", modelName)
        val messages = JSONArray()
        val msg = JSONObject()
        msg.put("role", "user")
        msg.put("content", prompt)
        messages.put(msg)
        json.put("messages", messages)
        json.put("temperature", 0.2)
        return json.toString()
    }

    fun extractContent(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{") && trimmed.contains("\"timing_offset_ms\"")) {
            return trimmed
        }
        return try {
            val json = JSONObject(trimmed)
            val choices = json.optJSONArray("choices") ?: return null
            if (choices.length() == 0) return null
            val message = choices.getJSONObject(0).optJSONObject("message") ?: return null
            message.optString("content", "").takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            null
        }
    }

    fun parse(raw: String): JSONObject? = Companion.parse(raw)

    companion object {
        private const val TAG = "CoachAgent"

        fun stripFences(raw: String): String {
            var s = raw.trim()
            if (s.startsWith("```")) {
                val firstNl = s.indexOf('\n')
                if (firstNl >= 0) s = s.substring(firstNl + 1)
                val lastFence = s.lastIndexOf("```")
                if (lastFence >= 0) s = s.substring(0, lastFence)
            }
            return s.trim()
        }

        fun parse(raw: String): JSONObject? {
            // Access instance-free: re-implement using a helper. We need extractContent logic too.
            val trimmed = raw.trim()
            val content = if (trimmed.startsWith("{") && trimmed.contains("\"timing_offset_ms\"")) {
                trimmed
            } else {
                try {
                    val json = JSONObject(trimmed)
                    val choices = json.optJSONArray("choices")
                    if (choices == null || choices.length() == 0) null
                    else choices.getJSONObject(0).optJSONObject("message")
                        ?.optString("content", "")?.takeIf { it.isNotBlank() }
                } catch (e: Exception) {
                    null
                }
            } ?: raw
            val stripped = stripFences(content)
            return try {
                val json = JSONObject(stripped)
                if (!json.has("timing_offset_ms") || !json.has("aggression") || !json.has("shot_bias")) {
                    LogBuffer.w(TAG, "candidate missing required field(s)")
                    return null
                }
                val offset = json.get("timing_offset_ms")
                if (offset !is Number) {
                    LogBuffer.w(TAG, "timing_offset_ms wrong type")
                    return null
                }
                val agg = json.get("aggression")
                if (agg !is Number) {
                    LogBuffer.w(TAG, "aggression wrong type")
                    return null
                }
                val biasObj = json.optJSONObject("shot_bias") ?: run {
                    LogBuffer.w(TAG, "shot_bias missing or wrong type")
                    return null
                }
                for (shot in 2..9) {
                    val key = shot.toString()
                    if (!biasObj.has(key)) {
                        LogBuffer.w(TAG, "shot_bias missing key $key")
                        return null
                    }
                    if (biasObj.get(key) !is Number) {
                        LogBuffer.w(TAG, "shot_bias[$key] wrong type")
                        return null
                    }
                }
                json
            } catch (e: Exception) {
                LogBuffer.w(TAG, "candidate parse failed: ${e.message}")
                null
            }
        }
    }
}