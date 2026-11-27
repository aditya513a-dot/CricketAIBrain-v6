package com.cricketai.brain.overlay

import com.cricketai.brain.agent.GameState
import com.cricketai.brain.core.AppState
import java.util.Locale

/**
 * Pure formatter for the always-on-top status chip (small, never touchable).
 * Kept separate from the Android view so every state maps to a stable string
 * that JVM tests can assert.
 */
object StatusChipModel {

    fun format(state: AppState.State, snapshot: GameState.Snapshot): String {
        val scoreLine = String.format(
            Locale.US,
            "%d/%d  %.1f ov",
            snapshot.score,
            snapshot.wickets,
            snapshot.overs
        )
        return when (state) {
            AppState.State.PLAYING -> "PLAY  $scoreLine"
            AppState.State.PAUSED -> "PAUSED  $scoreLine"
            AppState.State.RECORDING -> "REC  $scoreLine"
            AppState.State.CALIBRATING -> "CAL"
            AppState.State.IDLE -> "IDLE"
        }
    }
}
