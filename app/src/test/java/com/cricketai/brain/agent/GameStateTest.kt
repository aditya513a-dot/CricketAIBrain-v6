package com.cricketai.brain.agent

import com.cricketai.brain.core.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GameStateTest {

    private fun ball(
        shot: Int = 2,
        runs: Int = 1,
        wicket: Boolean = false,
        timingErrorMs: Int = 0
    ) = BallOutcome(shot, runs, wicket, timingErrorMs)

    @Test
    fun overFiresOnTheSixthBallOnly() {
        val state = GameState()
        val results = (1..7).map { id ->
            state.recordBall(ball(runs = 1), id.toLong())
        }

        assertNull(results[4])
        assertNotNull(results[5])
        assertEquals(1f, results[5]!!.overs, 1e-4f)
        assertNull(results[6])
    }

    @Test
    fun overSummaryCarriesLastSix() {
        val state = GameState()
        var summary: OverCompleted? = null
        for (id in 1..6) {
            summary = state.recordBall(ball(shot = 2 + (id % 8)), id.toLong())
        }
        assertNotNull(summary)
        assertEquals(6, summary!!.lastSix.size)
    }

    @Test
    fun lastSixCapsAtSixAndKeepsNewestLast() {
        val state = GameState()
        for (id in 1..8) {
            state.recordBall(ball(shot = 2 + ((id - 1) % 8)), id.toLong())
        }
        val lastSix = state.snapshot().lastSix
        assertEquals(6, lastSix.size)
        assertEquals(2 + 7, lastSix.last().shot)
    }

    @Test
    fun wicketUpdatesCounters() {
        val state = GameState()
        state.recordBall(ball(wicket = true), 1L)
        val snapshot = state.snapshot()
        assertEquals(1, snapshot.wickets)
        assertEquals(0, snapshot.ballsSinceWicket)
    }

    @Test
    fun ballsSinceWicketGrowsAfterAWicket() {
        val state = GameState()
        state.recordBall(ball(wicket = true), 1L)
        state.recordBall(ball(), 2L)
        state.recordBall(ball(), 3L)
        state.recordBall(ball(), 4L)
        assertEquals(3, state.snapshot().ballsSinceWicket)
    }

    @Test
    fun oversAndRunRateAreDerivedFromBalls() {
        val state = GameState()
        for (id in 1..6) {
            state.recordBall(ball(runs = 2), id.toLong())
        }
        val snapshot = state.snapshot()
        assertEquals(1f, snapshot.overs, 1e-4f)
        assertEquals(12f, snapshot.runRate, 1e-4f)
    }

    @Test
    fun duplicateBallIdIsIgnored() {
        val state = GameState()
        state.recordBall(ball(runs = 4), 5L)
        val before = state.snapshot()

        assertNull(state.recordBall(ball(runs = 6), 5L))
        val after = state.snapshot()

        assertEquals(before.score, after.score)
        assertEquals(before.balls, after.balls)

        // A fresh id is accepted even when the same ball count continues.
        assertNull(state.recordBall(ball(runs = 1), 6L))
        assertEquals(before.score + 1, state.snapshot().score)
        assertEquals(before.balls + 1, state.snapshot().balls)
    }

    @Test
    fun confirmedScoreSyncsIntoState() {
        val state = GameState()
        state.applyConfirmedScore(42)
        assertEquals(42, state.snapshot().score)
    }

    @Test
    fun stateSurvivesPrefsRoundTrip() {
        val prefs = Prefs.fromBaseDir(File("unused"))
        val first = GameState(prefs)
        for (id in 1..6) {
            first.recordBall(ball(runs = 2, wicket = false), id.toLong())
        }
        first.recordBall(ball(runs = 0, wicket = true), 7L)

        val second = GameState(prefs)
        val snapshot = second.snapshot()
        assertEquals(12, snapshot.score)
        assertEquals(1, snapshot.wickets)
        // Only whole overs persist, so the 7th ball resumes at the over start.
        assertEquals(6, snapshot.balls)
    }

    @Test
    fun resetClearsEverything() {
        val state = GameState()
        state.recordBall(ball(runs = 6), 1L)
        state.reset()

        val snapshot = state.snapshot()
        assertEquals(0, snapshot.score)
        assertEquals(0, snapshot.wickets)
        assertEquals(0, snapshot.balls)
        assertTrue(snapshot.lastSix.isEmpty())

        // The id guard is reset too, so a fresh session can start at id 1.
        state.recordBall(ball(runs = 1), 1L)
        assertEquals(1, state.snapshot().balls)
        assertEquals(1, state.snapshot().score)
    }
}
