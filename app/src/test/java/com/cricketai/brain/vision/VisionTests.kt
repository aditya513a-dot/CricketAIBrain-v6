package com.cricketai.brain.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualDisplayThrottleTest {

    @Test
    fun firstCallAlwaysRecreates() {
        val throttle = VirtualDisplayThrottle()
        assertTrue(throttle.shouldRecreate(1080, 2400, 1000L))
    }

    @Test
    fun smallDeltaOrFastTimeBlocked() {
        val throttle = VirtualDisplayThrottle()
        assertTrue(throttle.shouldRecreate(1080, 2400, 1000L))

        // Same size, 1 second later (too fast < 2s)
        assertFalse(throttle.shouldRecreate(1080, 2400, 2000L))

        // Size change by 5 px (<= 8 px threshold), 3 seconds later
        assertFalse(throttle.shouldRecreate(1085, 2400, 4500L))
    }

    @Test
    fun largeDeltaAndEnoughTimeAllowed() {
        val throttle = VirtualDisplayThrottle()
        assertTrue(throttle.shouldRecreate(1080, 2400, 1000L))

        // Size change by 10 px (> 8 px) AND 2.5 seconds later (>= 2000ms)
        assertTrue(throttle.shouldRecreate(1095, 2400, 3500L))
    }
}

@Suppress("DEPRECATION")
class ScoreOcrTest {

    @Test
    fun twoFrameDebounceConfirmsScore() {
        val ocr = ScoreOcr()
        // First reading: 12 (pending)
        assertEquals(0, ocr.feedRawReading(12))
        // Second consecutive reading: 12 (confirmed)
        assertEquals(12, ocr.feedRawReading(12))
    }

    @Test
    fun impossibleJumpRejected() {
        val ocr = ScoreOcr()
        ocr.feedRawReading(10)
        ocr.feedRawReading(10) // confirmed 10

        // Jump of 10 runs on single ball (> 7 runs delta) -> rejected
        assertEquals(10, ocr.feedRawReading(20))
        assertEquals(10, ocr.feedRawReading(20))
    }
}
