package com.cricketai.brain.agent

import com.cricketai.brain.brain.ReflexBrain

/**
 * One manually confirmed ball outcome from the REC reward pad.
 *
 * The id is monotonic per REC session so a double tap can never log the same
 * ball twice (same spirit as [GameState]'s ball-id guard).
 */
data class ManualReward(
    val feedbackId: Long,
    val shot: Int,
    val runs: Int,
    val wicket: Boolean,
    val timingErrorMs: Int,
    val x: Int,
    val y: Int,
    val sessionId: String?
) {
    /** Short label for the reward pad status line. */
    val label: String
        get() = if (wicket) "W" else runs.toString()
}

/**
 * Pure state machine behind the REC reward pad.
 *
 * Flow: owner taps a shot button (A/B/X/Y), the pad arms the pending shot, then
 * the owner taps a result (0/1/2/3/4/6 or WICKET). A result without an armed
 * shot is rejected, so a stray tap can never create training data. SKIP clears
 * the pending shot without producing feedback.
 */
class RewardPadModel(
    private val maxRuns: Int = MAX_RUNS
) {

    private data class Pending(
        val shot: Int,
        val timingErrorMs: Int,
        val x: Int,
        val y: Int,
        val sessionId: String?
    )

    private var pending: Pending? = null
    private var counter = 0L
    private var submitted = 0

    /** Arms the pad for [shot]; returns false for a shot code outside 2..9. */
    @Synchronized
    fun arm(
        shot: Int,
        timingErrorMs: Int,
        x: Int,
        y: Int,
        sessionId: String? = null
    ): Boolean {
        if (shot !in ReflexBrain.ACTIONS) return false
        pending = Pending(shot, timingErrorMs, x, y, sessionId)
        return true
    }

    /**
     * Confirms the pending ball.
     *
     * @return the reward, or null when no shot is armed (stray tap) so the
     *   caller can log "ignored" and never write a fake sample.
     */
    @Synchronized
    fun submit(runs: Int, wicket: Boolean): ManualReward? {
        val armed = pending ?: return null
        pending = null
        counter++
        submitted++
        val safeRuns = runs.coerceIn(0, maxRuns)
        return ManualReward(
            feedbackId = counter,
            shot = armed.shot,
            runs = safeRuns,
            wicket = wicket,
            timingErrorMs = armed.timingErrorMs,
            x = armed.x,
            y = armed.y,
            sessionId = armed.sessionId
        )
    }

    /** Drops the armed shot without feedback. @return true when something was pending. */
    @Synchronized
    fun skip(): Boolean {
        val had = pending != null
        pending = null
        return had
    }

    @Synchronized
    fun reset() {
        pending = null
    }

    @Synchronized
    fun isArmed(): Boolean = pending != null

    @Synchronized
    fun pendingShot(): Int? = pending?.shot

    @Synchronized
    fun pendingTimingErrorMs(): Int? = pending?.timingErrorMs

    @Synchronized
    fun submittedCount(): Int = submitted

    companion object {
        /** Highest manual outcome (a six); the detector's >7 guard does not apply here. */
        const val MAX_RUNS = 6
    }
}
