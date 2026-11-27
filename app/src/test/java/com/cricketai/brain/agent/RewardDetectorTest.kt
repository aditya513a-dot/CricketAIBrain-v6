package com.cricketai.brain.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RewardDetectorTest {

    /** Confirms a baseline of 0 and then a delta of [runs] on the next ball. */
    private fun detectorWithRuns(runs: Int): RewardDetector {
        val detector = RewardDetector()
        detector.reset(0)
        detector.feedScore(0)
        detector.feedScore(0)
        detector.feedScore(runs)
        detector.feedScore(runs)
        return detector
    }

    @Test
    fun singleReadingDoesNotConfirm() {
        val detector = RewardDetector()
        assertEquals(ScoreEvent.None, detector.feedScore(12))
        assertEquals(0, detector.lastConfirmedScore())
    }

    @Test
    fun twoIdenticalReadingsSetTheBaseline() {
        val detector = RewardDetector()
        assertEquals(ScoreEvent.None, detector.feedScore(12))
        assertEquals(ScoreEvent.Baseline(12), detector.feedScore(12))
        assertEquals(12, detector.lastConfirmedScore())
    }

    @Test
    fun secondBallDeltaIsConfirmed() {
        val detector = RewardDetector()
        detector.reset(10)
        detector.feedScore(10)
        detector.feedScore(10)

        detector.feedScore(14)
        assertEquals(ScoreEvent.Confirmed(14, 4), detector.feedScore(14))
    }

    @Test
    fun badFrameBetweenReadingsResetsDebounce() {
        val detector = RewardDetector()
        detector.reset(10)

        assertEquals(ScoreEvent.None, detector.feedScore(14))
        assertEquals(ScoreEvent.None, detector.feedScore(99))
        assertEquals(ScoreEvent.None, detector.feedScore(14))
        assertEquals(ScoreEvent.Confirmed(14, 4), detector.feedScore(14))
    }

    @Test
    fun jumpOverSevenRunsIsRejected() {
        val detector = RewardDetector()
        detector.reset(10)

        detector.feedScore(20)
        val event = detector.feedScore(20)

        assertTrue(event is ScoreEvent.JumpRejected)
        assertEquals(10, detector.lastConfirmedScore())
        assertNull(detector.poll(shot = 4, timingErrorMs = 0))
    }

    @Test
    fun exactSevenRunsIsAccepted() {
        val detector = RewardDetector()
        detector.reset(10)
        detector.feedScore(17)
        assertEquals(ScoreEvent.Confirmed(17, 7), detector.feedScore(17))
    }

    @Test
    fun repeatedRejectedReadingsResyncWithoutReward() {
        val detector = RewardDetector()
        detector.reset(10)

        val events = (1..6).map { detector.feedScore(20) }

        assertTrue(events.any { it is ScoreEvent.Resynced })
        assertEquals(20, detector.lastConfirmedScore())
        assertNull(detector.poll(shot = 4, timingErrorMs = 0))
    }

    @Test
    fun scoreGoingBackwardsResyncsWithoutReward() {
        val detector = RewardDetector()
        detector.reset(40)

        detector.feedScore(30)
        assertTrue(detector.feedScore(30) is ScoreEvent.Resynced)
        assertEquals(30, detector.lastConfirmedScore())
        assertNull(detector.poll(shot = 4, timingErrorMs = 0))
    }

    @Test
    fun wicketNeedsTwoConsecutiveFrames() {
        val detector = RewardDetector()

        assertFalse(detector.feedWicket(true))
        assertTrue(detector.feedWicket(true))
        // Latched: a third visible frame must not fire again.
        assertFalse(detector.feedWicket(true))

        // A clear frame re-arms the detector.
        assertFalse(detector.feedWicket(false))
        assertFalse(detector.feedWicket(true))
        assertTrue(detector.feedWicket(true))
    }

    @Test
    fun pollReturnsNullWhenNothingIsPending() {
        val detector = RewardDetector()
        detector.reset(0)
        detector.feedScore(0)
        detector.feedScore(0)

        assertNull(detector.poll(shot = 4, timingErrorMs = 0))
    }

    @Test
    fun rewardForRunsIncludesGoodTimingBonus() {
        val reward = detectorWithRuns(4).poll(shot = 4, timingErrorMs = 10)

        assertNotNull(reward)
        val ball = reward!!
        assertEquals(4, ball.runs)
        assertEquals(4, ball.shot)
        assertFalse(ball.wicket)
        assertEquals(5.0, ball.reward, 1e-9)
    }

    @Test
    fun wicketAppliesThePenalty() {
        val detector = RewardDetector()
        detector.reset(0)
        detector.feedWicket(true)
        detector.feedWicket(true)

        val reward = detector.poll(shot = 2, timingErrorMs = 0)

        assertNotNull(reward)
        val ball = reward!!
        assertTrue(ball.wicket)
        // -50 wicket plus +1 perfect-timing bonus.
        assertEquals(-49.0, ball.reward, 1e-9)
    }

    @Test
    fun wicketPenaltyIsClampedAtTheFloor() {
        val detector = RewardDetector()
        detector.reset(0)
        detector.feedWicket(true)
        detector.feedWicket(true)

        val reward = detector.poll(shot = 2, timingErrorMs = 500)

        assertNotNull(reward)
        assertEquals(-51.0, reward!!.reward, 1e-9)
    }

    @Test
    fun timingBonusTiersAreApplied() {
        assertEquals(5.0, detectorWithRuns(4).poll(4, 20)!!.reward, 1e-9)
        assertEquals(5.0, detectorWithRuns(4).poll(4, -20)!!.reward, 1e-9)
        assertEquals(4.0, detectorWithRuns(4).poll(4, 60)!!.reward, 1e-9)
        assertEquals(3.0, detectorWithRuns(4).poll(4, 61)!!.reward, 1e-9)
    }

    @Test
    fun dotBallCanBeArmedForAZeroRunReward() {
        val detector = RewardDetector()
        detector.reset(0)
        detector.armDotBall()

        val reward = detector.poll(shot = 2, timingErrorMs = 10)

        assertNotNull(reward)
        val ball = reward!!
        assertEquals(0, ball.runs)
        assertFalse(ball.wicket)
        // Dot ball with perfect timing still yields the small timing bonus.
        assertEquals(1.0, ball.reward, 1e-9)
    }

    @Test
    fun armingADotBallDoesNotOverrideAConfirmedDelta() {
        val detector = detectorWithRuns(4)
        detector.armDotBall()

        val reward = detector.poll(shot = 4, timingErrorMs = 0)

        assertNotNull(reward)
        assertEquals(4, reward!!.runs)
    }

    @Test
    fun pollClearsPendingState() {
        val detector = detectorWithRuns(4)
        assertNotNull(detector.poll(4, 0))
        assertNull(detector.poll(4, 0))
    }

    @Test
    fun ballIdIsMonotonic() {
        val detector = detectorWithRuns(4)
        val first = detector.poll(4, 0)

        detector.feedScore(5)
        detector.feedScore(5)
        val second = detector.poll(4, 0)

        assertNotNull(first)
        assertNotNull(second)
        assertTrue(second!!.ballId > first!!.ballId)
    }

    @Test
    fun resetClearsPendingState() {
        val detector = detectorWithRuns(4)
        detector.reset(0)

        assertNull(detector.poll(4, 0))
        assertEquals(0, detector.lastConfirmedScore())
    }
}
