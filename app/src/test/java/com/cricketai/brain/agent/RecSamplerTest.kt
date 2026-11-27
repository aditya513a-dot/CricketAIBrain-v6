package com.cricketai.brain.agent

import com.cricketai.brain.brain.FeatureExtractor
import com.cricketai.brain.brain.ReflexBrain
import com.cricketai.brain.vision.CalRect
import com.cricketai.brain.vision.CalibrationData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RecSamplerTest {

    private lateinit var sampler: RecSampler
    private lateinit var calibration: CalibrationData

    @Before
    fun setUp() {
        sampler = RecSampler()
        calibration = CalibrationData(
            screenWidth = 64,
            screenHeight = 64,
            aimRegion = CalRect(0, 0, 64, 64),
            scoreRegion = CalRect(0, 0, 16, 16),
            wicketRegion = CalRect(0, 0, 16, 16),
            meterRegion = CalRect(0, 0, 64, 12)
        )
    }

    private fun frame(meterX: Int = 32): GameFrame {
        val width = 64
        val height = 64
        val stride = width * 4
        val pixels = ByteArray(stride * height)
        val x = meterX.coerceIn(0, width - 1)
        val offset = 4 * stride + x * 4
        pixels[offset] = 0xFF.toByte() // R
        pixels[offset + 1] = 0
        pixels[offset + 2] = 0
        pixels[offset + 3] = 0xFF.toByte() // A
        return GameFrame(width, height, stride, pixels, 0L)
    }

    @Test
    fun sampleContainsRealExtractedFeatures() {
        val sample = sampler.sample(
            shot = 3,
            x = 500,
            y = 1700,
            frame = frame(),
            calibration = calibration,
            snapshot = RecSampler.EMPTY_SNAPSHOT,
            sessionId = "rec_test",
            nowMs = 1234L
        )

        assertNotNull(sample)
        val resolved = sample!!
        assertEquals(1234L, resolved.ts)
        assertEquals(3, resolved.shot)
        assertEquals(500, resolved.x)
        assertEquals(1700, resolved.y)
        assertEquals("rec_test", resolved.sessionId)
        assertEquals(FeatureExtractor.FEATURE_COUNT, resolved.state.size)
        assertEquals(0.5f, resolved.state[FeatureExtractor.F_METER_POSITION], 1e-4f)
        assertEquals(0.5f, resolved.meter.position, 1e-4f)
    }

    @Test
    fun meterColourIsPackedFromTheExtractedChannels() {
        val sample = sampler.sample(
            shot = 2,
            x = 0,
            y = 0,
            frame = frame(meterX = 32),
            calibration = calibration,
            snapshot = RecSampler.EMPTY_SNAPSHOT,
            sessionId = "s"
        )!!

        // The synthetic meter pixel is pure red.
        assertEquals(0xFF, (sample.meter.color shr 16) and 0xFF)
        assertEquals(0x00, (sample.meter.color shr 8) and 0xFF)
        assertEquals(0x00, sample.meter.color and 0xFF)
        assertEquals(0xFF, (sample.meter.color ushr 24) and 0xFF)
    }

    @Test
    fun invalidShotCodesAreNotRecorded() {
        for (shot in listOf(0, 1, 10)) {
            assertNull(
                sampler.sample(shot, 0, 0, frame(), calibration, RecSampler.EMPTY_SNAPSHOT, "s")
            )
        }
        for (shot in ReflexBrain.ACTIONS) {
            assertNotNull(
                sampler.sample(shot, 0, 0, frame(), calibration, RecSampler.EMPTY_SNAPSHOT, "s")
            )
        }
    }

    @Test
    fun missingFrameStillKeepsTheOwnersLabel() {
        val sample = sampler.sample(
            shot = 6,
            x = 10,
            y = 20,
            frame = null,
            calibration = calibration,
            snapshot = RecSampler.EMPTY_SNAPSHOT,
            sessionId = "s"
        )

        assertNotNull(sample)
        assertEquals(6, sample!!.shot)
        assertTrue(sample.state.all { it == 0f })
        assertEquals(0f, sample.meter.position, 0f)
    }

    @Test
    fun resetStartsAFreshTrajectory() {
        sampler.sample(1 + 2, 0, 0, frame(0), calibration, RecSampler.EMPTY_SNAPSHOT, "s")
        sampler.reset()

        val sample = sampler.sample(
            shot = 4,
            x = 0,
            y = 0,
            frame = frame(32),
            calibration = calibration,
            snapshot = RecSampler.EMPTY_SNAPSHOT,
            sessionId = "s"
        )!!

        // Ball deltas are zero on the first frame after a reset (state index 6).
        assertEquals(0f, sample.state[6], 0f)
    }
}
