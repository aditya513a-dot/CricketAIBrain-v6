package com.cricketai.brain.agent

import com.cricketai.brain.brain.FeatureExtractor
import com.cricketai.brain.brain.ReflexBrain
import com.cricketai.brain.brain.TrainingLog
import com.cricketai.brain.vision.CalibrationData

/**
 * Builds real REC training samples instead of the old placeholder zeros.
 *
 * One instance owns one [FeatureExtractor] so the ball trajectory deltas keep
 * their history across taps inside a REC session. Pure Kotlin (no Android
 * types), which keeps the REC labelling path covered by JVM tests.
 */
class RecSampler(
    private val extractor: FeatureExtractor = FeatureExtractor()
) {

    /**
     * @return the sample to persist, or null for a shot code outside 2..9.
     *   A missing frame still produces a zero state so the owner's labels are
     *   never silently dropped; [ImitationBootstrap] ignores such samples.
     */
    fun sample(
        shot: Int,
        x: Int,
        y: Int,
        frame: GameFrame?,
        calibration: CalibrationData,
        snapshot: GameState.Snapshot,
        sessionId: String,
        nowMs: Long = System.currentTimeMillis()
    ): TrainingLog.TrainingSample? {
        if (shot !in ReflexBrain.ACTIONS) return null

        val state = if (frame != null) {
            extractor.extract(frame, calibration, snapshot)
        } else {
            FloatArray(FeatureExtractor.FEATURE_COUNT)
        }
        val meter = TrainingLog.MeterInfo(
            color = meterColor(state),
            position = state[FeatureExtractor.F_METER_POSITION]
        )
        return TrainingLog.TrainingSample(
            ts = nowMs,
            shot = shot,
            x = x,
            y = y,
            meter = meter,
            state = state,
            sessionId = sessionId
        )
    }

    fun reset() = extractor.reset()

    /** Packs the normalised meter RGB back into an opaque ARGB int. */
    fun meterColor(state: FloatArray): Int {
        if (state.size <= FeatureExtractor.F_METER_BLUE) return 0xFF00FF00.toInt()
        val r = channel(state[FeatureExtractor.F_METER_RED])
        val g = channel(state[FeatureExtractor.F_METER_GREEN])
        val b = channel(state[FeatureExtractor.F_METER_BLUE])
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun channel(value: Float): Int {
        if (!value.isFinite()) return 0
        return (value.coerceIn(0f, 1f) * 255f).toInt()
    }

    companion object {
        /** Snapshot used when no match bookkeeping is available yet. */
        val EMPTY_SNAPSHOT = GameState.Snapshot(
            score = 0,
            wickets = 0,
            balls = 0,
            lastSix = emptyList(),
            ballsSinceWicket = 0
        )
    }
}
