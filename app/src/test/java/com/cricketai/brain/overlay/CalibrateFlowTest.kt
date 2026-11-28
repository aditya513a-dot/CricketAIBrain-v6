package com.cricketai.brain.overlay

import com.cricketai.brain.vision.CalRect
import com.cricketai.brain.vision.CalibrationData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for CalibrateSession (step progression, SCORE_REGION, SKIP POINT,
 * GAMEPAD_BUTTONS and results).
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

        // Step 3: WICKET_REGION (two taps) -> advances into the button calibration
        session.onTouchEvent(400, 800)
        finished = session.onTouchEvent(600, 1100)
        assertEquals(false, finished)
        assertEquals(CalibrateSession.Step.BTN_A, session.currentStep)

        // Step 4..8: gamepad buttons (skip through to the end)
        repeat(5) { session.skipCurrentStep() }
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

    @Test
    fun testGamepadButtonCaptureStoresTheTappedRect() {
        val session = CalibrateSession(1080, 2400)
        session.skipCurrentStep() // SCORE_REGION
        session.skipCurrentStep() // WICKET_REGION
        session.skipCurrentStep() // BTN_A

        session.onTouchEvent(100, 100)
        assertEquals(CalibrateSession.Step.BTN_A, session.currentStep)
        session.onTouchEvent(200, 200)
        assertEquals(CalibrateSession.Step.BTN_B, session.currentStep)

        val data = session.getResultData()
        assertNotNull(data.buttonA)
        assertEquals(CalRect(100, 100, 200, 200), data.buttonA)
    }

    @Test
    fun testSkippedGamepadButtonsFallBackToDefaults() {
        val session = CalibrateSession(1080, 2400)
        repeat(8) { session.skipCurrentStep() }

        val data = session.getResultData()
        assertNotNull("aim stick default must exist", data.aimStick)
        assertNotNull("button A default must exist", data.buttonA)
        assertNotNull("button B default must exist", data.buttonB)
        assertNotNull("button X default must exist", data.buttonX)
        assertNotNull("button Y default must exist", data.buttonY)
    }
}
