package com.cricketai.brain.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RewardPadTest {

    private lateinit var pad: RewardPadModel

    @Before
    fun setUp() {
        pad = RewardPadModel()
    }

    @Test
    fun armThenSubmitProducesTheFullFeedbackRecord() {
        assertTrue(pad.arm(shot = 4, timingErrorMs = -12, x = 540, y = 1600, sessionId = "rec_1"))

        val reward = pad.submit(runs = 2, wicket = false)

        assertNotNull(reward)
        val resolved = reward!!
        assertEquals(1L, resolved.feedbackId)
        assertEquals(4, resolved.shot)
        assertEquals(2, resolved.runs)
        assertFalse(resolved.wicket)
        assertEquals(-12, resolved.timingErrorMs)
        assertEquals(540, resolved.x)
        assertEquals(1600, resolved.y)
        assertEquals("rec_1", resolved.sessionId)
        assertEquals("2", resolved.label)
        assertFalse("a submitted shot is no longer armed", pad.isArmed())
    }

    @Test
    fun submitWithoutAnArmedShotIsRejected() {
        assertNull(pad.submit(runs = 1, wicket = false))
        assertEquals(0, pad.submittedCount())
    }

    @Test
    fun invalidShotCodesCanNeverArm() {
        for (shot in listOf(0, 1, 10, -2)) {
            assertFalse("shot=$shot", pad.arm(shot, 0, 0, 0, null))
            assertFalse(pad.isArmed())
        }
        assertTrue(pad.arm(9, 0, 0, 0, null))
    }

    @Test
    fun armingAgainReplacesThePendingShot() {
        pad.arm(shot = 2, timingErrorMs = 0, x = 10, y = 10, sessionId = "s")
        pad.arm(shot = 5, timingErrorMs = 30, x = 20, y = 20, sessionId = "s")

        assertEquals(5, pad.pendingShot())
        assertEquals(30, pad.pendingTimingErrorMs())

        val reward = pad.submit(runs = 0, wicket = true)!!
        assertEquals(5, reward.shot)
        assertEquals(30, reward.timingErrorMs)
    }

    @Test
    fun skipDropsThePendingShotWithoutFeedback() {
        pad.arm(shot = 3, timingErrorMs = 0, x = 1, y = 1, sessionId = "s")

        assertTrue(pad.skip())
        assertFalse(pad.isArmed())
        assertNull(pad.submit(runs = 1, wicket = false))
        assertFalse("nothing left to skip", pad.skip())
        assertEquals(0, pad.submittedCount())
    }

    @Test
    fun runsAreClampedIntoTheLegalRange() {
        pad.arm(shot = 6, timingErrorMs = 0, x = 0, y = 0, sessionId = "s")
        val negative = pad.submit(runs = -5, wicket = false)!!
        assertEquals(0, negative.runs)

        pad.arm(shot = 6, timingErrorMs = 0, x = 0, y = 0, sessionId = "s")
        val tooMany = pad.submit(runs = 99, wicket = false)!!
        assertEquals(RewardPadModel.MAX_RUNS, tooMany.runs)
    }

    @Test
    fun wicketKeepsAnyRunsThatWereAlsoScored() {
        pad.arm(shot = 8, timingErrorMs = 0, x = 0, y = 0, sessionId = "s")
        val reward = pad.submit(runs = 1, wicket = true)!!

        assertTrue(reward.wicket)
        assertEquals(1, reward.runs)
        assertEquals("W", reward.label)
    }

    @Test
    fun feedbackIdsStayMonotonicAcrossSubmissions() {
        pad.arm(shot = 2, timingErrorMs = 0, x = 0, y = 0, sessionId = "s")
        val first = pad.submit(0, false)!!
        pad.arm(shot = 3, timingErrorMs = 0, x = 0, y = 0, sessionId = "s")
        val second = pad.submit(4, false)!!

        assertTrue(second.feedbackId > first.feedbackId)
        assertEquals(2, pad.submittedCount())
    }

    @Test
    fun resetClearsOnlyThePendingShot() {
        pad.arm(shot = 7, timingErrorMs = 0, x = 0, y = 0, sessionId = "s")
        pad.submit(runs = 6, wicket = false)

        pad.arm(shot = 2, timingErrorMs = 0, x = 0, y = 0, sessionId = "s")
        pad.reset()

        assertFalse(pad.isArmed())
        assertEquals("submitted history is kept", 1, pad.submittedCount())
    }
}
