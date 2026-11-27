package com.cricketai.brain.coach

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoachAgentTest {

    private val validJson = """{"timing_offset_ms": 12, "aggression": 0.7, "shot_bias": {"2":1.0,"3":1.1,"4":1.2,"5":0.9,"6":1.3,"7":1.4,"8":0.8,"9":1.0}}"""

    @Test
    fun stripFencesRemovesJsonFence() {
        val fenced = "```json\n$validJson\n```"
        assertEquals(validJson, CoachAgent.stripFences(fenced))
    }

    @Test
    fun stripFencesLeavesPlainJson() {
        assertEquals(validJson, CoachAgent.stripFences(validJson))
    }

    @Test
    fun parseAcceptsValidJson() {
        assertNotNull(CoachAgent.parse(validJson))
    }

    @Test
    fun parseRejectsMissingField() {
        val missing = """{"timing_offset_ms": 5, "aggression": 0.5}"""
        assertNull(CoachAgent.parse(missing))
    }

    @Test
    fun parseRejectsWrongType() {
        val wrong = """{"timing_offset_ms": "five", "aggression": 0.5, "shot_bias": {"2":1.0,"3":1.0,"4":1.0,"5":1.0,"6":1.0,"7":1.0,"8":1.0,"9":1.0}}"""
        assertNull(CoachAgent.parse(wrong))
    }

    @Test
    fun parseRejectsMissingShotBiasKey() {
        val missing = """{"timing_offset_ms": 5, "aggression": 0.5, "shot_bias": {"2":1.0,"3":1.0,"4":1.0,"5":1.0,"6":1.0,"7":1.0,"8":1.0}}"""
        assertNull(CoachAgent.parse(missing))
    }

    @Test
    fun parseRejectsShotBiasWrongType() {
        val wrong = """{"timing_offset_ms": 5, "aggression": 0.5, "shot_bias": {"2":"high","3":1.0,"4":1.0,"5":1.0,"6":1.0,"7":1.0,"8":1.0,"9":1.0}}"""
        assertNull(CoachAgent.parse(wrong))
    }

    @Test
    fun parseHandlesFencedResponse() {
        assertNotNull(CoachAgent.parse("```json\n$validJson\n```"))
    }

    @Test
    fun parseHandlesOpenAiEnvelope() {
        val content = JSONObject()
        // build envelope programmatically to keep JSON valid
        val inner = org.json.JSONObject(validJson)
        val msg = org.json.JSONObject().put("content", inner.toString())
        val choice = org.json.JSONObject().put("message", msg)
        val choices = org.json.JSONArray().put(choice)
        val envelope = org.json.JSONObject().put("choices", choices).toString()
        assertNotNull(CoachAgent.parse(envelope))
    }

    @Test
    fun fetchReturnsNullWhenKeyMissing() {
        val agent = CoachAgent(transport = object : CoachTransport {
            override fun post(url: String, body: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): String? = "should not be called"
        }, keyProvider = { null })
        assertNull(agent.fetch(CoachRequest(0, 0, 0f, emptyList())))
    }

    @Test
    fun fetchUsesTransportAndReturnsBody() {
        val body = "response-body"
        val agent = CoachAgent(transport = object : CoachTransport {
            override fun post(url: String, body: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): String? = body
        }, keyProvider = { "secret-key" })
        // transport returns the canned body regardless of request payload
        val agent2 = CoachAgent(transport = object : CoachTransport {
            override fun post(url: String, body: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): String? = "response-body"
        }, keyProvider = { "secret-key" })
        assertEquals(body, agent2.fetch(CoachRequest(10, 1, 1f, emptyList())))
    }

    @Test
    fun fetchReturnsNullOnTransportException() {
        val agent = CoachAgent(transport = object : CoachTransport {
            override fun post(url: String, body: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): String? {
                throw RuntimeException("boom")
            }
        }, keyProvider = { "key" })
        assertNull(agent.fetch(CoachRequest(0, 0, 0f, emptyList())))
    }

    @Test
    fun buildRequestBodyContainsModelAndPrompt() {
        val agent = CoachAgent(transport = object : CoachTransport {
            override fun post(url: String, body: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): String? = null
        }, keyProvider = { "k" }, modelName = "test-model")
        val body = agent.buildRequestBody("hello")
        assertTrue(body.contains("test-model"))
        assertTrue(body.contains("hello"))
    }
}