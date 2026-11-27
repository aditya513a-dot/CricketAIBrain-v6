package com.cricketai.brain.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SharedStateTest {

    @Before
    fun setUp() {
        AppState.resetSharedForTest()
    }

    @After
    fun tearDown() {
        AppState.resetSharedForTest()
    }

    @Test
    fun sharedReturnsTheSameInstance() {
        val first = AppState.shared
        val second = AppState.shared
        assertSame(first, second)
    }

    @Test
    fun sharedStateIsVisibleEverywhere() {
        AppState.shared.transitionTo(AppState.State.PLAYING)
        assertEquals(AppState.State.PLAYING, AppState.shared.current())
        assertTrue(AppState.shared.isPlaying())
    }

    @Test
    fun resetSharedForTestStartsFromIdle() {
        AppState.shared.transitionTo(AppState.State.PLAYING)
        AppState.resetSharedForTest()
        assertEquals(AppState.State.IDLE, AppState.shared.current())
    }

    @Test
    fun resetSharedForTestDropsListeners() {
        var calls = 0
        AppState.shared.addListener(AppState.Listener { _, _ -> calls++ })
        AppState.resetSharedForTest()
        AppState.shared.transitionTo(AppState.State.PLAYING)
        assertEquals(0, calls)
    }

    @Test
    fun pauseSyncPausesOnlyPlaying() {
        assertEquals(
            AppState.State.PAUSED,
            PauseSync.nextState(AppState.State.PLAYING, paused = true)
        )
        assertNull(PauseSync.nextState(AppState.State.PAUSED, paused = true))
        assertNull(PauseSync.nextState(AppState.State.IDLE, paused = true))
        assertNull(PauseSync.nextState(AppState.State.RECORDING, paused = true))
        assertNull(PauseSync.nextState(AppState.State.CALIBRATING, paused = true))
    }

    @Test
    fun pauseSyncResumesOnlyPaused() {
        assertEquals(
            AppState.State.PLAYING,
            PauseSync.nextState(AppState.State.PAUSED, paused = false)
        )
        assertNull(PauseSync.nextState(AppState.State.PLAYING, paused = false))
        assertNull(PauseSync.nextState(AppState.State.IDLE, paused = false))
        assertNull(PauseSync.nextState(AppState.State.RECORDING, paused = false))
    }
}
