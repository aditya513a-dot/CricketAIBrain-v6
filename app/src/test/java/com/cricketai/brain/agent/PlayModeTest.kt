package com.cricketai.brain.agent

import com.cricketai.brain.core.AppState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayModeTest {

    // ──────────────────────────────────────────────────────────────────────
    // Menu toggle

    @Test
    fun idleStartsAPlaySession() {
        val decision = PlayMode.toggle(AppState.State.IDLE)

        assertEquals(PlayMenuAction.START, decision.action)
        assertEquals(AppState.State.PLAYING, decision.targetState)
        assertFalse(decision.cancelGestures)
        assertTrue(decision.clearPauseFlag)
    }

    @Test
    fun playingPausesAndCancelsGestures() {
        val decision = PlayMode.toggle(AppState.State.PLAYING)

        assertEquals(PlayMenuAction.PAUSE, decision.action)
        assertEquals(AppState.State.PAUSED, decision.targetState)
        assertTrue("R5: pause must cancel the in-flight sequence", decision.cancelGestures)
    }

    @Test
    fun pausedResumesAndClearsTheStaleKillSwitch() {
        val decision = PlayMode.toggle(AppState.State.PAUSED)

        assertEquals(PlayMenuAction.RESUME, decision.action)
        assertEquals(AppState.State.PLAYING, decision.targetState)
        assertTrue(decision.clearPauseFlag)
    }

    @Test
    fun recordingAndCalibrationBlockPlay() {
        for (state in listOf(AppState.State.RECORDING, AppState.State.CALIBRATING)) {
            val decision = PlayMode.toggle(state)
            assertEquals("state=$state", PlayMenuAction.BLOCKED, decision.action)
            assertNull(decision.targetState)
            assertTrue(decision.reason != null)
        }
    }

    @Test
    fun toggleMatrixCoversEveryState() {
        val expected = mapOf(
            AppState.State.IDLE to PlayMenuAction.START,
            AppState.State.PLAYING to PlayMenuAction.PAUSE,
            AppState.State.PAUSED to PlayMenuAction.RESUME,
            AppState.State.RECORDING to PlayMenuAction.BLOCKED,
            AppState.State.CALIBRATING to PlayMenuAction.BLOCKED
        )

        for (state in AppState.State.values()) {
            assertEquals("state=$state", expected.getValue(state), PlayMode.toggle(state).action)
        }
    }

    // ──────────────────────────────────────────────────────────────────────
    // Explicit STOP

    @Test
    fun stopLeavesPlayAndCancelsGestures() {
        for (state in listOf(AppState.State.PLAYING, AppState.State.PAUSED)) {
            val decision = PlayMode.stop(state)
            assertEquals("state=$state", PlayMenuAction.STOP, decision.action)
            assertEquals(AppState.State.IDLE, decision.targetState)
            assertTrue(decision.cancelGestures)
        }
    }

    @Test
    fun stopOutsidePlayDoesNothing() {
        for (state in listOf(
            AppState.State.IDLE,
            AppState.State.RECORDING,
            AppState.State.CALIBRATING
        )) {
            val decision = PlayMode.stop(state)
            assertEquals("state=$state", PlayMenuAction.NONE, decision.action)
            assertFalse(decision.cancelGestures)
            assertEquals(state, decision.targetState)
        }
    }

    // ──────────────────────────────────────────────────────────────────────
    // Labels

    @Test
    fun labelsTellWhatTheNextTapDoes() {
        assertEquals("PLAY", PlayMode.toggleLabel(AppState.State.IDLE))
        assertTrue(PlayMode.toggleLabel(AppState.State.PLAYING).startsWith("PAUSE"))
        assertEquals("RESUME", PlayMode.toggleLabel(AppState.State.PAUSED))
        assertTrue(PlayMode.toggleLabel(AppState.State.RECORDING).contains("busy"))
        assertTrue(PlayMode.toggleLabel(AppState.State.CALIBRATING).contains("busy"))
    }

    // ──────────────────────────────────────────────────────────────────────
    // Agent tick mapping (R6 pause continuity)

    @Test
    fun pausedIsStillAnActivePlaySession() {
        val tick = TickStateResolver.resolve(AppState.State.PAUSED, pauseFlag = false)

        assertTrue("pause must not end the session", tick.playing)
        assertTrue(tick.paused)
        assertTrue(tick.active)
    }

    @Test
    fun playingRunsDecisionsWhenTheKillSwitchIsClear() {
        val tick = TickStateResolver.resolve(AppState.State.PLAYING, pauseFlag = false)

        assertTrue(tick.playing)
        assertFalse(tick.paused)
        assertTrue(tick.active)
    }

    @Test
    fun staleVolumeDownFlagStillFreezesAPlayingSession() {
        val tick = TickStateResolver.resolve(AppState.State.PLAYING, pauseFlag = true)

        assertTrue(tick.playing)
        assertTrue("safety: no gesture may slip out", tick.paused)
    }

    @Test
    fun nonPlayStatesNeverRunTheAgent() {
        for (state in listOf(
            AppState.State.IDLE,
            AppState.State.RECORDING,
            AppState.State.CALIBRATING
        )) {
            for (flag in listOf(false, true)) {
                val tick = TickStateResolver.resolve(state, flag)
                assertFalse("state=$state flag=$flag", tick.playing)
                assertFalse("state=$state flag=$flag", tick.paused)
                assertFalse("state=$state flag=$flag", tick.active)
            }
        }
    }
}
