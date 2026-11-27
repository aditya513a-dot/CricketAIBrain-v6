package com.cricketai.brain.overlay

import com.cricketai.brain.agent.PlayMode
import com.cricketai.brain.core.AppState

/** Identity of one radial-menu entry, so labels stay pure and testable. */
enum class RadialMenuAction {
    CALIBRATE,
    TOGGLE_REC,
    TOGGLE_PLAY,
    STOP_PLAY,
    COACH_KEY,
    EXIT
}

data class RadialMenuEntry(
    val action: RadialMenuAction,
    val label: String
)

/**
 * Pure builder for the radial-menu contents.
 *
 * Labels follow the shared [AppState] so the menu always says what the next tap
 * will do (PLAY / PAUSE / RESUME / STOP REC). The Android controller only turns
 * these entries into bounded buttons (R3).
 */
object RadialMenuModel {

    fun entries(state: AppState.State): List<RadialMenuEntry> {
        val entries = mutableListOf<RadialMenuEntry>()
        entries.add(RadialMenuEntry(RadialMenuAction.CALIBRATE, "CAL (Calibration)"))
        entries.add(
            RadialMenuEntry(
                RadialMenuAction.TOGGLE_REC,
                if (state == AppState.State.RECORDING) "STOP REC (Save & Learn)" else "REC (Record & Learn)"
            )
        )
        entries.add(RadialMenuEntry(RadialMenuAction.TOGGLE_PLAY, PlayMode.toggleLabel(state)))
        if (state == AppState.State.PLAYING || state == AppState.State.PAUSED) {
            entries.add(RadialMenuEntry(RadialMenuAction.STOP_PLAY, "STOP PLAY"))
        }
        entries.add(RadialMenuEntry(RadialMenuAction.COACH_KEY, "Coach Key"))
        entries.add(RadialMenuEntry(RadialMenuAction.EXIT, "EXIT"))
        return entries
    }

    fun entryCount(state: AppState.State): Int = entries(state).size
}
