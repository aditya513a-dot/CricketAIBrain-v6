package com.cricketai.brain.agent

import com.cricketai.brain.core.AppState

/**
 * What the radial-menu PLAY button should do for the current state.
 *
 * Pure Kotlin so the whole mode-toggle matrix is covered by JVM tests; the
 * Android shell only executes the decision.
 */
enum class PlayMenuAction {
    /** IDLE -> PLAYING: a fresh session starts and a safety snapshot is required. */
    START,

    /** PLAYING -> PAUSED: R6 kill switch from the menu. */
    PAUSE,

    /** PAUSED -> PLAYING. */
    RESUME,

    /** Leave PLAY and return to IDLE. */
    STOP,

    /** Mode change is illegal right now (CAL/REC); nothing happens. */
    BLOCKED,

    /** Nothing to do (already idle for STOP). */
    NONE
}

/** Resolved menu decision, including whether stale gestures must be cancelled (R5). */
data class PlayMenuDecision(
    val action: PlayMenuAction,
    val targetState: AppState.State?,
    val cancelGestures: Boolean = false,
    val reason: String? = null,
    /**
     * The Volume-Down flag must be cleared before a fresh session starts,
     * otherwise the agent would see a stale "paused" kill switch.
     */
    val clearPauseFlag: Boolean = false
)

/** Pure PLAY/Pause state machine used by the radial menu (Step 8e). */
object PlayMode {

    fun toggle(current: AppState.State): PlayMenuDecision = when (current) {
        AppState.State.IDLE -> PlayMenuDecision(
            action = PlayMenuAction.START,
            targetState = AppState.State.PLAYING,
            cancelGestures = false,
            clearPauseFlag = true
        )

        AppState.State.PLAYING -> PlayMenuDecision(
            action = PlayMenuAction.PAUSE,
            targetState = AppState.State.PAUSED,
            cancelGestures = true
        )

        AppState.State.PAUSED -> PlayMenuDecision(
            action = PlayMenuAction.RESUME,
            targetState = AppState.State.PLAYING,
            cancelGestures = false,
            clearPauseFlag = true
        )

        AppState.State.RECORDING -> PlayMenuDecision(
            action = PlayMenuAction.BLOCKED,
            targetState = null,
            reason = "Stop REC before starting PLAY"
        )

        AppState.State.CALIBRATING -> PlayMenuDecision(
            action = PlayMenuAction.BLOCKED,
            targetState = null,
            reason = "Finish calibration before starting PLAY"
        )
    }

    /** Explicit STOP action for the menu and for EXIT cleanup. */
    fun stop(current: AppState.State): PlayMenuDecision = when (current) {
        AppState.State.PLAYING, AppState.State.PAUSED -> PlayMenuDecision(
            action = PlayMenuAction.STOP,
            targetState = AppState.State.IDLE,
            // R5: leaving PLAY invalidates every in-flight sequence.
            cancelGestures = true
        )

        else -> PlayMenuDecision(
            action = PlayMenuAction.NONE,
            targetState = current,
            reason = "Not in a PLAY session"
        )
    }

    /** Label for the dynamic PLAY / PAUSE menu entry. */
    fun toggleLabel(current: AppState.State): String = when (current) {
        AppState.State.PLAYING -> "PAUSE (Vol Down)"
        AppState.State.PAUSED -> "RESUME"
        AppState.State.RECORDING, AppState.State.CALIBRATING -> "PLAY (busy)"
        AppState.State.IDLE -> "PLAY"
    }
}

/**
 * What [AgentEngine] must be told for the current app state.
 *
 * PAUSED still counts as an active PLAY session: pause freezes decisions but
 * must not end the session, otherwise resuming would demand a new safety
 * snapshot and throw away the deferred RL queue (R6).
 */
data class AgentTickState(
    val playing: Boolean,
    val paused: Boolean,
    val active: Boolean
)

object TickStateResolver {

    fun resolve(state: AppState.State, pauseFlag: Boolean): AgentTickState = when (state) {
        AppState.State.PLAYING -> AgentTickState(
            playing = true,
            // A stale Volume-Down flag is still honoured so no gesture slips out.
            paused = pauseFlag,
            active = true
        )

        AppState.State.PAUSED -> AgentTickState(playing = true, paused = true, active = true)

        AppState.State.IDLE,
        AppState.State.RECORDING,
        AppState.State.CALIBRATING -> AgentTickState(playing = false, paused = false, active = false)
    }
}
