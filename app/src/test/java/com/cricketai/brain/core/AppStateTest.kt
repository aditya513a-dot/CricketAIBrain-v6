package com.cricketai.brain.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppStateTest {

    @Test
    fun playPauseCycleWorks() {
        val machine = AppState()
        assertEquals(AppState.State.IDLE, machine.current())

        assertTrue(machine.transitionTo(AppState.State.PLAYING))
        assertTrue(machine.isPlaying())
        assertTrue(machine.transitionTo(AppState.State.PAUSED))
        assertTrue(machine.isActive())
        assertTrue(machine.transitionTo(AppState.State.PLAYING))
        assertTrue(machine.reset())
        assertEquals(AppState.State.IDLE, machine.current())
    }

    @Test
    fun illegalTransitionIsRejected() {
        val machine = AppState()
        assertTrue(machine.transitionTo(AppState.State.PLAYING))

        assertFalse(machine.transitionTo(AppState.State.RECORDING))
        assertFalse(machine.transitionTo(AppState.State.CALIBRATING))
        assertEquals(AppState.State.PLAYING, machine.current())
    }

    @Test
    fun calibrationAndRecordingOnlyLeaveIdle() {
        val machine = AppState()
        assertTrue(machine.transitionTo(AppState.State.CALIBRATING))
        assertTrue(machine.reset())

        assertTrue(machine.transitionTo(AppState.State.RECORDING))
        assertTrue(machine.isRecording())
        assertFalse(machine.transitionTo(AppState.State.PAUSED))
        assertTrue(machine.reset())
    }

    @Test
    fun listenersReceiveTransitionsAndCanBeRemoved() {
        val machine = AppState()
        val events = mutableListOf<String>()
        val listener = AppState.Listener { from, to -> events.add("$from->$to") }

        assertTrue(machine.addListener(listener))
        machine.transitionTo(AppState.State.PLAYING)
        machine.transitionTo(AppState.State.PAUSED)
        assertEquals(listOf("IDLE->PLAYING", "PLAYING->PAUSED"), events)

        assertTrue(machine.removeListener(listener))
        machine.transitionTo(AppState.State.IDLE)
        assertEquals(2, events.size)
    }

    @Test
    fun sameStateIsANoOp() {
        val machine = AppState()
        var calls = 0
        machine.addListener(AppState.Listener { _, _ -> calls++ })

        assertTrue(machine.transitionTo(AppState.State.IDLE))
        assertEquals(0, calls)
    }

    @Test
    fun throwingListenerDoesNotBreakTheMachine() {
        val machine = AppState()
        machine.addListener(AppState.Listener { _, _ -> throw IllegalStateException("boom") })

        assertTrue(machine.transitionTo(AppState.State.PLAYING))
        assertEquals(AppState.State.PLAYING, machine.current())
    }
}
