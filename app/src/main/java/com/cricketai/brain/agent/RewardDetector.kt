package com.cricketai.brain.agent

import com.cricketai.brain.core.LogBuffer
import kotlin.math.abs

private const val TAG = "RewardDetector"

/** Result of feeding one raw score reading. */
sealed class ScoreEvent {
    /** Reading not yet confirmed, or confirmed but unchanged. */
    object None : ScoreEvent()

    /** First ever confirmed reading; used as the starting point, never rewarded. */
    data class Baseline(val total: Int) : ScoreEvent()

    /** Two consecutive identical readings confirmed a legal per-ball delta. */
    data class Confirmed(val total: Int, val delta: Int) : ScoreEvent()

    /** Confirmed jump larger than [RewardDetector.MAX_BALL_RUNS]; never rewarded. */
    data class JumpRejected(val raw: Int, val delta: Int) : ScoreEvent()

    /** Score moved backwards or stayed impossible; baseline moved without reward. */
    data class Resynced(val total: Int) : ScoreEvent()
}

/** One ball's reward, ready for the policy-gradient update. */
data class BallReward(
    val ballId: Long,
    val shot: Int,
    val runs: Int,
    val wicket: Boolean,
    val timingErrorMs: Int,
    val reward: Double,
    val confirmedScore: Int
)

/**
 * Noise-hardened score / wicket detector (AGENTS.md §7).
 *
 * A score sample is confirmed only after two consecutive identical readings, so
 * a single bad OCR frame can never touch the weights. A confirmed jump of more
 * than [MAX_BALL_RUNS] is rejected and logged; if the same impossible value
 * persists, the baseline is resynced without paying a reward, so a stuck OCR
 * cannot freeze the detector forever.
 *
 * Wicket detection is edge-triggered and also needs two consecutive frames.
 *
 * Pure Kotlin: no Android types, deterministic, fully JVM-testable.
 */
class RewardDetector(
    private val maxBallRuns: Int = MAX_BALL_RUNS,
    private val wicketPenalty: Double = WICKET_PENALTY,
    private val goodTimingMs: Int = GOOD_TIMING_MS,
    private val okTimingMs: Int = OK_TIMING_MS,
    private val maxRejectedSamples: Int = MAX_REJECTED_SAMPLES
) {

    private var confirmedScore = 0
    private var hasBaseline = false

    private var pendingRaw = -1
    private var pendingCount = 0

    private var rejectedRaw = -1
    private var rejectedCount = 0

    private var pendingRuns: Int? = null
    private var pendingWicket = false

    private var wicketFrames = 0
    private var wicketLatched = false

    private var ballId = 0L

    /**
     * Feeds one raw OCR reading from the score region.
     * Call at the same cadence as the frame source (~2 readings per second).
     */
    @Synchronized
    fun feedScore(rawScore: Int): ScoreEvent {
        if (rawScore < 0) return ScoreEvent.None

        if (rawScore == pendingRaw) {
            pendingCount++
        } else {
            pendingRaw = rawScore
            pendingCount = 1
        }
        if (pendingCount < 2) return ScoreEvent.None

        if (!hasBaseline) {
            hasBaseline = true
            confirmedScore = rawScore
            return ScoreEvent.Baseline(rawScore)
        }

        val delta = rawScore - confirmedScore
        if (delta < 0) {
            confirmedScore = rawScore
            pendingRuns = null
            LogBuffer.w(TAG, "score went backwards, resynced to $rawScore")
            return ScoreEvent.Resynced(rawScore)
        }

        if (delta > maxBallRuns) {
            if (rawScore == rejectedRaw) {
                rejectedCount++
            } else {
                rejectedRaw = rawScore
                rejectedCount = 1
            }
            LogBuffer.w(
                TAG,
                "suspicious score jump +$delta ($confirmedScore -> $rawScore) rejected"
            )
            if (rejectedCount >= maxRejectedSamples) {
                confirmedScore = rawScore
                rejectedRaw = -1
                rejectedCount = 0
                pendingRuns = null
                LogBuffer.w(TAG, "score baseline resynced to $rawScore without reward")
                return ScoreEvent.Resynced(rawScore)
            }
            return ScoreEvent.JumpRejected(rawScore, delta)
        }

        if (delta == 0) return ScoreEvent.None

        confirmedScore = rawScore
        pendingRuns = delta
        return ScoreEvent.Confirmed(rawScore, delta)
    }

    /**
     * Feeds one wicket-region observation.
     * @return true only on the frame that confirms a wicket (edge-triggered).
     */
    @Synchronized
    fun feedWicket(visible: Boolean): Boolean {
        if (!visible) {
            wicketFrames = 0
            wicketLatched = false
            return false
        }
        if (wicketLatched) return false
        wicketFrames++
        if (wicketFrames >= WICKET_CONFIRM_FRAMES) {
            wicketLatched = true
            pendingWicket = true
            return true
        }
        return false
    }

    /**
     * Arms a zero-run reward for a ball that produced no score change (dot ball).
     * The agent loop calls this once per completed ball, after the reward window
     * for the OCR delta has elapsed. Never overrides a confirmed delta or wicket.
     */
    @Synchronized
    fun armDotBall() {
        if (pendingRuns == null && !pendingWicket) {
            pendingRuns = 0
        }
    }

    /**
     * Builds the pending ball reward, if any. Returns null when nothing was
     * confirmed since the last poll, so a caller can poll every tick safely.
     */
    @Synchronized
    fun poll(shot: Int, timingErrorMs: Int): BallReward? {
        val runs = pendingRuns
        val wicket = pendingWicket
        if (runs == null && !wicket) return null

        pendingRuns = null
        pendingWicket = false

        val safeRuns = (runs ?: 0).coerceIn(0, maxBallRuns)
        val bonus = when {
            abs(timingErrorMs) <= goodTimingMs -> TIMING_BONUS
            abs(timingErrorMs) <= okTimingMs -> 0.0
            else -> -TIMING_BONUS
        }
        val penalty = if (wicket) wicketPenalty else 0.0
        val minReward = -(wicketPenalty + TIMING_BONUS)
        val maxReward = maxBallRuns + TIMING_BONUS
        val reward = (safeRuns - penalty + bonus).coerceIn(minReward, maxReward)

        ballId++
        return BallReward(
            ballId = ballId,
            shot = shot,
            runs = safeRuns,
            wicket = wicket,
            timingErrorMs = timingErrorMs,
            reward = reward,
            confirmedScore = confirmedScore
        )
    }

    /** Clears pending state. The ball id stays monotonic so [GameState] keeps its guard. */
    @Synchronized
    fun reset(initialScore: Int = 0) {
        confirmedScore = initialScore.coerceAtLeast(0)
        hasBaseline = initialScore > 0
        pendingRaw = -1
        pendingCount = 0
        rejectedRaw = -1
        rejectedCount = 0
        pendingRuns = null
        pendingWicket = false
        wicketFrames = 0
        wicketLatched = false
    }

    @Synchronized
    fun lastConfirmedScore(): Int = confirmedScore

    @Synchronized
    fun currentBallId(): Long = ballId

    companion object {
        const val MAX_BALL_RUNS = 7
        const val WICKET_PENALTY = 50.0
        const val GOOD_TIMING_MS = 20
        const val OK_TIMING_MS = 60
        const val MAX_REJECTED_SAMPLES = 3
        const val TIMING_BONUS = 1.0
        const val WICKET_CONFIRM_FRAMES = 2
    }
}
