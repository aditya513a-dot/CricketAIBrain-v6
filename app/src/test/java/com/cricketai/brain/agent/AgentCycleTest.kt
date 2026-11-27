package com.cricketai.brain.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class AgentCycleTest {

    @Test
    fun notPlayingDoesNothing() {
        val cycle = AgentCycle()
        assertEquals(
            AgentStep.NONE,
            cycle.onTick(1000L, playing = false, paused = false, ballVisible = true)
        )
        assertEquals(AgentPhase.WAITING_FOR_BALL, cycle.phase)
    }

    @Test
    fun pausedRequestsCancelOnce() {
        val cycle = AgentCycle()
        assertEquals(AgentStep.CANCEL, cycle.onTick(1000L, playing = true, paused = true, ballVisible = true))
        assertEquals(AgentStep.NONE, cycle.onTick(1010L, playing = true, paused = true, ballVisible = true))
        assertEquals(AgentPhase.PAUSED, cycle.phase)
    }

    @Test
    fun decidesOnlyOncePerBall() {
        val cycle = AgentCycle()
        assertEquals(AgentStep.DECIDE, cycle.onTick(1000L, playing = true, paused = false, ballVisible = true))
        assertEquals(AgentStep.NONE, cycle.onTick(1010L, playing = true, paused = false, ballVisible = true))
    }

    @Test
    fun decisionArmsTheOutcomePhase() {
        val cycle = AgentCycle()
        cycle.onTick(1000L, playing = true, paused = false, ballVisible = true)
        cycle.onDecisionMade(1000L)

        assertEquals(AgentPhase.AWAITING_OUTCOME, cycle.phase)
        assertEquals(AgentStep.NONE, cycle.onTick(1500L, playing = true, paused = false, ballVisible = true))

        cycle.onOutcome()
        assertEquals(AgentPhase.WAITING_FOR_BALL, cycle.phase)
    }

    @Test
    fun minimumGapBetweenBallsIsEnforced() {
        val cycle = AgentCycle(minBallGapMs = 1200L)
        cycle.onTick(1000L, playing = true, paused = false, ballVisible = true)
        cycle.onDecisionMade(1000L)
        cycle.onOutcome()

        assertEquals(AgentStep.NONE, cycle.onTick(1500L, playing = true, paused = false, ballVisible = true))
        assertEquals(AgentStep.DECIDE, cycle.onTick(2200L, playing = true, paused = false, ballVisible = true))
    }

    @Test
    fun pauseThenResumeDecidesAgain() {
        val cycle = AgentCycle()
        assertEquals(AgentStep.CANCEL, cycle.onTick(1000L, playing = true, paused = true, ballVisible = true))
        assertEquals(AgentStep.DECIDE, cycle.onTick(1010L, playing = true, paused = false, ballVisible = true))
    }

    @Test
    fun ballNotVisibleDoesNotDecide() {
        val cycle = AgentCycle()
        assertEquals(AgentStep.NONE, cycle.onTick(1000L, playing = true, paused = false, ballVisible = false))
        assertEquals(AgentPhase.WAITING_FOR_BALL, cycle.phase)
    }

    @Test
    fun resetReturnsToTheWaitingPhase() {
        val cycle = AgentCycle()
        cycle.onTick(1000L, playing = true, paused = false, ballVisible = true)
        cycle.onDecisionMade(1000L)

        cycle.reset()

        assertEquals(AgentPhase.WAITING_FOR_BALL, cycle.phase)
        assertEquals(AgentStep.DECIDE, cycle.onTick(5000L, playing = true, paused = false, ballVisible = true))
    }
}
