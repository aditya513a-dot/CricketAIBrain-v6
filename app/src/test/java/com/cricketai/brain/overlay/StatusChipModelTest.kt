package com.cricketai.brain.overlay

import com.cricketai.brain.agent.GameState
import com.cricketai.brain.core.AppState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusChipModelTest {

    private fun snapshot(score: Int = 24, wickets: Int = 2, balls: Int = 12) =
        GameState.Snapshot(
            score = score,
            wickets = wickets,
            balls = balls,
            lastSix = emptyList(),
            ballsSinceWicket = 0
        )

    @Test
    fun playingShowsStateScoreWicketsAndOvers() {
        val text = StatusChipModel.format(AppState.State.PLAYING, snapshot())

        assertTrue(text.startsWith("PLAY"))
        assertTrue(text.contains("24/2"))
        assertTrue(text.contains("2.0 ov"))
    }

    @Test
    fun pausedKeepsTheSameNumbers() {
        val text = StatusChipModel.format(AppState.State.PAUSED, snapshot())

        assertTrue(text.startsWith("PAUSED"))
        assertTrue(text.contains("24/2"))
    }

    @Test
    fun recordingHasItsOwnPrefix() {
        val text = StatusChipModel.format(AppState.State.RECORDING, snapshot(8, 0, 6))

        assertTrue(text.startsWith("REC"))
        assertTrue(text.contains("8/0"))
        assertTrue(text.contains("1.0 ov"))
    }

    @Test
    fun idleAndCalibrationAreShortLabels() {
        assertEquals("IDLE", StatusChipModel.format(AppState.State.IDLE, snapshot()))
        assertEquals("CAL", StatusChipModel.format(AppState.State.CALIBRATING, snapshot()))
    }

    @Test
    fun zeroScoreIsFormattedCorrectly() {
        val text = StatusChipModel.format(AppState.State.PLAYING, snapshot(0, 0, 0))

        assertTrue(text.contains("0/0"))
        assertTrue(text.contains("0.0 ov"))
    }
}
