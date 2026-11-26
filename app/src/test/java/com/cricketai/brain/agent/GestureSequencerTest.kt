package com.cricketai.brain.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureSequencerTest {

    @Test
    fun tokensAreMonotonic() {
        val sequencer = GestureSequencer()
        val first = sequencer.beginSequence()
        val second = sequencer.beginSequence()
        val third = sequencer.beginSequence()

        assertTrue(first < second)
        assertTrue(second < third)
    }

    @Test
    fun startingASequenceInvalidatesThePreviousOne() {
        val sequencer = GestureSequencer()
        val stale = sequencer.beginSequence()
        val current = sequencer.beginSequence()

        assertFalse(sequencer.isActive(stale))
        assertTrue(sequencer.isActive(current))
    }

    @Test
    fun cancelAllInvalidatesEveryKnownToken() {
        val sequencer = GestureSequencer()
        val tokens = (1..5).map { sequencer.beginSequence() }

        val cancelled = sequencer.cancelAll()

        tokens.forEach { assertFalse(sequencer.isActive(it)) }
        assertFalse(sequencer.isActive(cancelled))
    }

    @Test
    fun newSequenceAfterCancelAllStaysActive() {
        val sequencer = GestureSequencer()
        sequencer.beginSequence()
        val cancelled = sequencer.cancelAll()

        val fresh = sequencer.beginSequence()

        assertTrue(fresh > cancelled)
        assertTrue(sequencer.isActive(fresh))
        assertFalse(sequencer.isActive(cancelled))
    }

    @Test
    fun runIfActiveSkipsStaleAndRunsCurrent() {
        val sequencer = GestureSequencer()
        val stale = sequencer.beginSequence()
        val current = sequencer.beginSequence()
        var runs = 0

        val staleRan = sequencer.runIfActive(stale) { runs++ }
        val currentRan = sequencer.runIfActive(current) { runs++ }

        assertFalse(staleRan)
        assertTrue(currentRan)
        assertEquals(1, runs)
    }

    @Test
    fun cancelAllIsSafeWithNoSequences() {
        val sequencer = GestureSequencer()

        val token = sequencer.cancelAll()

        assertFalse(sequencer.isActive(token))
        assertEquals(0L, sequencer.currentToken() - token)
    }
}
