package com.cricketai.brain.coach

import com.cricketai.brain.agent.BallOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptBuilderTest {

    private fun request() = CoachRequest(
        score = 120,
        wickets = 3,
        overs = 12.4f,
        lastSix = listOf(
            BallOutcome(shot = 4, runs = 2, wicket = false, timingErrorMs = -18),
            BallOutcome(shot = 6, runs = 6, wicket = false, timingErrorMs = 5),
            BallOutcome(shot = 2, runs = 0, wicket = false, timingErrorMs = 0),
            BallOutcome(shot = 7, runs = 0, wicket = true, timingErrorMs = 30),
            BallOutcome(shot = 3, runs = 1, wicket = false, timingErrorMs = -4),
            BallOutcome(shot = 5, runs = 4, wicket = false, timingErrorMs = 12)
        )
    )

    @Test
    fun promptContainsScoreWicketsOvers() {
        val p = PromptBuilder.build(request())
        assertTrue(p.contains("120/3"))
        assertTrue(p.contains("12.4"))
    }

    @Test
    fun promptContainsAllSixBalls() {
        val p = PromptBuilder.build(request())
        for (i in 1..6) assertTrue(p.contains("ball $i:"))
    }

    @Test
    fun promptContainsShotAndRuns() {
        val p = PromptBuilder.build(request())
        assertTrue(p.contains("4 -> 2"))
        assertTrue(p.contains("6 -> 6"))
    }

    @Test
    fun promptNeverContainsImageOrPixelData() {
        val p = PromptBuilder.build(request())
        val lower = p.lowercase()
        assertFalse(lower.contains("base64"))
        assertFalse(lower.contains("screenshot"))
        assertFalse(lower.contains("pixel"))
        assertFalse(lower.contains("frame"))
    }

    @Test
    fun promptEndsWithJsonInstruction() {
        val p = PromptBuilder.build(request())
        assertTrue(p.contains("Reply ONLY as JSON"))
        assertTrue(p.contains("timing_offset_ms"))
        assertTrue(p.contains("shot_bias"))
    }

    @Test
    fun emptyLastSixStillProducesSixLines() {
        val r = request().copy(lastSix = emptyList())
        val p = PromptBuilder.build(r)
        var count = 0
        for (line in p.lines()) if (line.startsWith("ball ")) count++
        assertEquals(6, count)
    }
}