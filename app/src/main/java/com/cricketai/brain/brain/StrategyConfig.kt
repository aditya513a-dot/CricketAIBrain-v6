package com.cricketai.brain.brain

import com.cricketai.brain.core.LogBuffer
import org.json.JSONObject

/**
 * StrategyConfig: holds the coach-provided strategy (timing_offset_ms, aggression, shot_bias).
 * Validation + hard clamps applied on every candidate (AGENTS.md §9).
 * Thread-safe: @Volatile current instance, single-threaded CoachExecutor writes.
 */
class StrategyConfig {

    private val TAG = "StrategyConfig"

    @Volatile
    private var current = Strategy.DEFAULT

    /** Returns the currently active strategy (safe to read from agent thread). */
    fun current(): Strategy = current

    /**
     * Attempts to apply a candidate strategy from coach JSON.
     * Validates schema, clamps all fields, and activates on success.
     * Returns true if applied, false if rejected (logs reason).
     */
    fun applyCandidate(json: JSONObject): Boolean {
        // 1) Required fields check
        if (!json.has("timing_offset_ms") || !json.has("aggression") || !json.has("shot_bias")) {
            LogBuffer.w(TAG, "Candidate missing required field(s)")
            return false
        }

        // 2) Parse + clamp
        val timingOffsetMs: Int
        val aggression: Double
        val shotBias = mutableMapOf<Int, Double>()

        try {
            // timing_offset_ms: -50..50, fallback 0
            val rawOffset = json.get("timing_offset_ms")
            val offsetVal = when (rawOffset) {
                is Int -> rawOffset
                is Long -> rawOffset.toInt()
                is Double -> rawOffset.toInt()
                else -> {
                    LogBuffer.w(TAG, "timing_offset_ms wrong type: ${rawOffset.javaClass}")
                    0
                }
            }
            timingOffsetMs = offsetVal.coerceIn(-50, 50)

            // aggression: 0.0..1.0, fallback 0.5
            val rawAgg = json.get("aggression")
            val aggVal = when (rawAgg) {
                is Double -> rawAgg
                is Float -> rawAgg.toDouble()
                is Int -> rawAgg.toDouble()
                is Long -> rawAgg.toDouble()
                else -> {
                    LogBuffer.w(TAG, "aggression wrong type: ${rawAgg.javaClass}")
                    0.5
                }
            }
            if (!aggVal.isFinite()) {
                LogBuffer.w(TAG, "aggression non-finite")
                aggression = 0.5
            } else {
                aggression = aggVal.coerceIn(0.0, 1.0)
            }

            // shot_bias: map "2".."9" -> weight 0.0..3.0, fallback 1.0
            val biasObj = json.getJSONObject("shot_bias")
            for (shot in 2..9) {
                val key = shot.toString()
                if (biasObj.has(key)) {
                    val raw = biasObj.get(key)
                    val w = when (raw) {
                        is Double -> raw
                        is Float -> raw.toDouble()
                        is Int -> raw.toDouble()
                        is Long -> raw.toDouble()
                        else -> {
                            LogBuffer.w(TAG, "shot_bias[$key] wrong type")
                            1.0
                        }
                    }
                    if (w.isFinite()) {
                        shotBias[shot] = w.coerceIn(0.0, 3.0)
                    } else {
                        LogBuffer.w(TAG, "shot_bias[$key] non-finite")
                        shotBias[shot] = 1.0
                    }
                } else {
                    shotBias[shot] = 1.0
                }
            }

            // Ensure all 8 shots have entries (defensive)
            for (shot in 2..9) {
                shotBias.getOrPut(shot) { 1.0 }
            }
        } catch (e: Exception) {
            LogBuffer.w(TAG, "Candidate parse/clamp failed", e)
            return false
        }

        // 3) All good → activate
        val candidate = Strategy(
            timingOffsetMs = timingOffsetMs,
            aggression = aggression,
            shotBias = shotBias
        )
        current = candidate
        LogBuffer.i(TAG, "Strategy activated: offset=${candidate.timingOffsetMs}ms agg=${candidate.aggression} biases=${candidate.shotBias}")
        return true
    }

    /** Loads strategy from JSON (used by ModelStore.loadActive). */
    fun loadFromJson(json: JSONObject) {
        val timingOffsetMs = json.optInt("timing_offset_ms", 0).coerceIn(-50, 50)
        val aggression = json.optDouble("aggression", 0.5).coerceIn(0.0, 1.0)
        val shotBias = mutableMapOf<Int, Double>()
        val biasObj = json.optJSONObject("shot_bias") ?: JSONObject()
        for (shot in 2..9) {
            val key = shot.toString()
            val w = biasObj.optDouble(key, 1.0)
            shotBias[shot] = if (w.isFinite()) w.coerceIn(0.0, 3.0) else 1.0
        }
        current = Strategy(timingOffsetMs, aggression, shotBias)
    }

    /** Converts current strategy to JSON for persistence. */
    fun toJson(): JSONObject {
        val s = current()
        val json = JSONObject()
        json.put("timing_offset_ms", s.timingOffsetMs)
        json.put("aggression", s.aggression)
        val biasObj = JSONObject()
        for (shot in 2..9) {
            biasObj.put(shot.toString(), s.shotBias[shot] ?: 1.0)
        }
        json.put("shot_bias", biasObj)
        return json
    }

    data class Strategy(
        val timingOffsetMs: Int = 0,
        val aggression: Double = 0.5,
        val shotBias: Map<Int, Double> = mapOf(
            2 to 1.0, 3 to 1.0, 4 to 1.0, 5 to 1.0,
            6 to 1.0, 7 to 1.0, 8 to 1.0, 9 to 1.0
        )
    ) {
        companion object {
            val DEFAULT = Strategy()
        }

        /** Returns biased probabilities: p'[a] ∝ p[a] × shot_bias[a], renormalized. */
        fun applyBias(rawProbs: FloatArray): FloatArray {
            val out = FloatArray(rawProbs.size)
            var sum = 0.0
            for (i in rawProbs.indices) {
                val shot = ReflexBrain.ACTIONS[i]
                val bias = shotBias[shot] ?: 1.0
                val v = rawProbs[i].toDouble() * bias
                out[i] = v.toFloat()
                sum += v
            }
            if (!sum.isFinite() || sum <= 0.0) {
                // Fallback to uniform if something went wrong
                val uniform = 1f / rawProbs.size
                out.fill(uniform)
                return out
            }
            for (i in out.indices) {
                out[i] = (out[i] / sum).toFloat()
            }
            return out
        }
    }
}