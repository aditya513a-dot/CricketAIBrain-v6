package com.cricketai.brain.overlay

import com.cricketai.brain.core.AppState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadialMenuModelTest {

    private fun actions(state: AppState.State): List<RadialMenuAction> =
        RadialMenuModel.entries(state).map { it.action }

    @Test
    fun idleMenuOffersCalRecPlayCoachAndExit() {
        val actions = actions(AppState.State.IDLE)

        assertEquals(
            listOf(
                RadialMenuAction.CALIBRATE,
                RadialMenuAction.TOGGLE_REC,
                RadialMenuAction.TOGGLE_PLAY,
                RadialMenuAction.COACH_KEY,
                RadialMenuAction.EXIT
            ),
            actions
        )
        assertFalse(actions.contains(RadialMenuAction.STOP_PLAY))
    }

    @Test
    fun idlePlayLabelIsPlay() {
        val play = RadialMenuModel.entries(AppState.State.IDLE)
            .first { it.action == RadialMenuAction.TOGGLE_PLAY }
        assertEquals("PLAY", play.label)
    }

    @Test
    fun playingMenuAddsStopAndShowsPause() {
        val entries = RadialMenuModel.entries(AppState.State.PLAYING)

        assertTrue(entries.any { it.action == RadialMenuAction.STOP_PLAY })
        val play = entries.first { it.action == RadialMenuAction.TOGGLE_PLAY }
        assertTrue(play.label.startsWith("PAUSE"))
    }

    @Test
    fun pausedMenuOffersResumeAndStop() {
        val entries = RadialMenuModel.entries(AppState.State.PAUSED)

        assertTrue(entries.any { it.action == RadialMenuAction.STOP_PLAY })
        assertEquals(
            "RESUME",
            entries.first { it.action == RadialMenuAction.TOGGLE_PLAY }.label
        )
    }

    @Test
    fun recordingMenuTurnsRecIntoStopRec() {
        val entries = RadialMenuModel.entries(AppState.State.RECORDING)
        val rec = entries.first { it.action == RadialMenuAction.TOGGLE_REC }

        assertTrue(rec.label.startsWith("STOP REC"))
        assertFalse(entries.any { it.action == RadialMenuAction.STOP_PLAY })
    }

    @Test
    fun everyStateAlwaysHasCalCoachAndExit() {
        for (state in AppState.State.values()) {
            val actions = actions(state)
            assertTrue("state=$state", actions.contains(RadialMenuAction.CALIBRATE))
            assertTrue("state=$state", actions.contains(RadialMenuAction.COACH_KEY))
            assertTrue("state=$state", actions.contains(RadialMenuAction.EXIT))
        }
    }

    @Test
    fun entryCountMatchesTheRenderedList() {
        for (state in AppState.State.values()) {
            assertEquals(
                RadialMenuModel.entries(state).size,
                RadialMenuModel.entryCount(state)
            )
        }
    }
}
