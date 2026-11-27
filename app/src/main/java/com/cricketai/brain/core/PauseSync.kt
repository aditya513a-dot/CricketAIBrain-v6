package com.cricketai.brain.core

/**
 * Hard Rule R6 bridge: the Volume-Down kill switch owns a boolean pause flag in
 * the accessibility service, while the rest of the app reads [AppState].
 *
 * Pure Kotlin so every combination of (state, paused) can be unit tested without
 * an AccessibilityService. Returning null means "leave the state machine alone".
 */
object PauseSync {

    fun nextState(current: AppState.State, paused: Boolean): AppState.State? = when {
        paused && current == AppState.State.PLAYING -> AppState.State.PAUSED
        !paused && current == AppState.State.PAUSED -> AppState.State.PLAYING
        else -> null
    }
}
