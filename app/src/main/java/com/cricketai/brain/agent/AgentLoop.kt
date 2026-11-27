package com.cricketai.brain.agent

/**
 * What the decision loop is currently doing.
 *
 * WAITING_FOR_BALL  — idle until the meter/ball is visible again
 * DECIDING          — a shot has been chosen but the taps are not dispatched yet
 * AWAITING_OUTCOME  — taps sent, waiting for the confirmed score/wicket reward
 * PAUSED            — Volume Down kill switch (R6)
 */
enum class AgentPhase {
    WAITING_FOR_BALL,
    DECIDING,
    AWAITING_OUTCOME,
    PAUSED
}

/** Action requested from the agent loop for this tick. */
enum class AgentStep {
    /** Nothing to do. */
    NONE,

    /** Pick and dispatch a shot now. */
    DECIDE,

    /** Cancel every in-flight gesture (pause / stop). */
    CANCEL
}

/**
 * Pure phase machine for AgentLoop: no Handler, no Android, no clocks of its own.
 * The Android orchestrator only forwards ticks and gestures; every decision that
 * can be wrong lives here and is covered by JVM tests.
 *
 * Guarantees:
 *  - at most one DECIDE per ball,
 *  - no DECIDE while paused or while not playing,
 *  - a minimum gap between decisions so one ball cannot trigger two taps,
 *  - a pause immediately requests CANCEL (R5/R6).
 */
class AgentCycle(
    private val minBallGapMs: Long = DEFAULT_MIN_BALL_GAP_MS
) {

    @Volatile
    private var phaseInternal = AgentPhase.WAITING_FOR_BALL

    private var lastDecisionAtMs = Long.MIN_VALUE

    val phase: AgentPhase
        get() = phaseInternal

    fun onTick(nowMs: Long, playing: Boolean, paused: Boolean, ballVisible: Boolean): AgentStep {
        if (paused) {
            if (phaseInternal != AgentPhase.PAUSED) {
                phaseInternal = AgentPhase.PAUSED
                return AgentStep.CANCEL
            }
            return AgentStep.NONE
        }

        if (!playing) {
            phaseInternal = AgentPhase.WAITING_FOR_BALL
            return AgentStep.NONE
        }

        if (phaseInternal == AgentPhase.PAUSED) {
            phaseInternal = AgentPhase.WAITING_FOR_BALL
        }
        if (phaseInternal == AgentPhase.DECIDING || phaseInternal == AgentPhase.AWAITING_OUTCOME) {
            return AgentStep.NONE
        }
        if (!ballVisible) return AgentStep.NONE

        if (lastDecisionAtMs != Long.MIN_VALUE && nowMs - lastDecisionAtMs < minBallGapMs) {
            return AgentStep.NONE
        }

        phaseInternal = AgentPhase.DECIDING
        return AgentStep.DECIDE
    }

    /** Call right after a decision has been dispatched. */
    fun onDecisionMade(nowMs: Long) {
        lastDecisionAtMs = nowMs
        phaseInternal = AgentPhase.AWAITING_OUTCOME
    }

    /** Call when the confirmed ball reward has been applied. */
    fun onOutcome() {
        phaseInternal = AgentPhase.WAITING_FOR_BALL
    }

    fun reset() {
        phaseInternal = AgentPhase.WAITING_FOR_BALL
        lastDecisionAtMs = Long.MIN_VALUE
    }

    companion object {
        const val DEFAULT_MIN_BALL_GAP_MS = 1200L
    }
}

// The Android orchestrator (HandlerThread + GestureSink wiring) is added in
// Step 8c so this file stays pure and unit-testable for now.
