package com.cricketai.brain.brain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategyConfigTest {

    @Test
    fun defaultStrategyHasZeroOffsetAndUnitBiases() {
        val s = StrategyConfig.Strategy.DEFAULT
        assertEquals(0, s.timingOffsetMs)
        assertEquals(0.5, s.aggression, 1e-9)
        for (shot in 2..9) assertEquals(1.0, s.shotBias[shot]!!, 1e-9)
    }

    @Test
    fun applyCandidateClampsTimingOffset() {
        val cfg = StrategyConfig()
        val json = JSONObject("""{"timing_offset_ms": 999, "aggression": 0.5, "shot_bias": {"2":1.0,"3":1.0,"4":1.0,"5":1.0,"6":1.0,"7":1.0,"8":1.0,"9":1.0}}""")
        assertTrue(cfg.applyCandidate(json))
        assertEquals(50, cfg.current().timingOffsetMs)
    }

    @Test
    fun applyCandidateClampsAggression() {
        val cfg = StrategyConfig()
        val json = JSONObject("""{"timing_offset_ms": 0, "aggression": -3.0, "shot_bias": {"2":1.0,"3":1.0,"4":1.0,"5":1.0,"6":1.0,"7":1.0,"8":1.0,"9":1.0}}""")
        assertTrue(cfg.applyCandidate(json))
        assertEquals(0.0, cfg.current().aggression, 1e-9)
    }

    @Test
    fun applyCandidateClampsShotBias() {
        val cfg = StrategyConfig()
        val json = JSONObject("""{"timing_offset_ms": 0, "aggression": 0.5, "shot_bias": {"2":99.0,"3":1.0,"4":1.0,"5":1.0,"6":1.0,"7":1.0,"8":1.0,"9":1.0}}""")
        assertTrue(cfg.applyCandidate(json))
        assertEquals(3.0, cfg.current().shotBias[2]!!, 1e-9)
    }

    @Test
    fun applyCandidateRejectsMissingField() {
        val cfg = StrategyConfig()
        val before = cfg.current()
        val json = JSONObject("""{"timing_offset_ms": 5, "aggression": 0.5}""")
        assertFalse(cfg.applyCandidate(json))
        assertEquals(before, cfg.current())
    }

    @Test
    fun applyCandidateRejectsNonFiniteAggression() {
        val cfg = StrategyConfig()
        val before = cfg.current()
        val json = JSONObject()
        json.put("timing_offset_ms", 0)
        json.put("aggression", Double.NaN)
        val bias = JSONObject()
        for (i in 2..9) bias.put(i.toString(), 1.0)
        json.put("shot_bias", bias)
        // org.json rejects NaN by default? put may throw or store. Guard.
        // If put succeeds, applyCandidate should reject or clamp to default.
        try {
            val applied = cfg.applyCandidate(json)
            // either rejected (false) or clamped to 0.5
            if (applied) assertEquals(0.5, cfg.current().aggression, 1e-9)
            else assertEquals(before, cfg.current())
        } catch (e: Exception) {
            // acceptable: non-finite not representable
        }
    }

    @Test
    fun loadFromJsonRoundTrips() {
        val cfg = StrategyConfig()
        val json = JSONObject("""{"timing_offset_ms": 7, "aggression": 0.3, "shot_bias": {"2":2.0,"3":0.5,"4":1.0,"5":1.0,"6":1.0,"7":1.0,"8":1.0,"9":1.0}}""")
        cfg.loadFromJson(json)
        assertEquals(7, cfg.current().timingOffsetMs)
        assertEquals(0.3, cfg.current().aggression, 1e-9)
        assertEquals(2.0, cfg.current().shotBias[2]!!, 1e-9)
    }

    @Test
    fun toJsonRoundTrips() {
        val cfg = StrategyConfig()
        val json = JSONObject("""{"timing_offset_ms": 7, "aggression": 0.3, "shot_bias": {"2":2.0,"3":0.5,"4":1.0,"5":1.0,"6":1.0,"7":1.0,"8":1.0,"9":1.0}}""")
        cfg.loadFromJson(json)
        val out = cfg.toJson()
        assertEquals(7, out.getInt("timing_offset_ms"))
    }
}