package com.cricketai.brain.overlay

import com.cricketai.brain.vision.CalibrationData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for CalibrateSession (step progression, SCORE_REGION, SKIP POINT, and results).
 */
class CalibrateFlowTest {

    @Test
    fun testCalibrationStepProgressionAndSkip() {
        val session = CalibrateSession(1080, 2400)
        assertEquals(CalibrateSession.Step.AIM_REGION, session.currentStep)

        // Step 1: AIM_REGION (two taps)
        session.onTouchEvent(100, 100)
        assertEquals(CalibrateSession.Step.AIM_REGION, session.currentStep) // waiting for second tap
        var finished = session.onTouchEvent(900, 1900)
        assertEquals(false, finished)
        assertEquals(CalibrateSession.Step.SCORE_REGION, session.currentStep)

        // Step 2: SCORE_REGION (skip)
        session.skipCurrentStep()
        assertEquals(CalibrateSession.Step.WICKET_REGION, session.currentStep)

        // Step 3: WICKET_REGION (two taps)
        session.onTouchEvent(400, 800)
        finished = session.onTouchEvent(600, 1100)
        assertTrue(finished)
        assertEquals(CalibrateSession.Step.COMPLETED, session.currentStep)

        val data: CalibrationData = session.getResultData()
        assertEquals(1080, data.screenWidth)
        assertEquals(2400, data.screenHeight)
        assertEquals(100, data.aimRegion.left)
        assertEquals(900, data.aimRegion.right)
    }

    @Test
    fun testCalibrationReset() {
        val session = CalibrateSession(1080, 2400)
        session.skipCurrentStep()
        assertEquals(CalibrateSession.Step.SCORE_REGION, session.currentStep)

        session.reset()
        assertEquals(CalibrateSession.Step.AIM_REGION, session.currentStep)
    }
}
