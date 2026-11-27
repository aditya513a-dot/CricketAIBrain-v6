package com.cricketai.brain.brain

import com.cricketai.brain.agent.BallOutcome
import com.cricketai.brain.agent.GameFrame
import com.cricketai.brain.agent.GameState
import com.cricketai.brain.vision.CalRect
import com.cricketai.brain.vision.CalibrationData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureExtractorTest {

    private fun frame(
        width: Int = 100,
        height: Int = 100,
        paint: (Int, Int) -> IntArray? = { _, _ -> null }
    ): GameFrame {
        val stride = width * 4
        val pixels = ByteArray(stride * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val rgb = paint(x, y) ?: continue
                val offset = y * stride + x * 4
                pixels[offset] = rgb[0].toByte()
                pixels[offset + 1] = rgb[1].toByte()
                pixels[offset + 2] = rgb[2].toByte()
                pixels[offset + 3] = (-1).toByte()
            }
        }
        return GameFrame(width, height, stride, pixels, 0L)
    }

    private fun calibration(meterRegion: CalRect = CalRect(0, 0, 100, 20)) = CalibrationData(
        screenWidth = 100,
        screenHeight = 100,
        aimRegion = CalRect(0, 0, 100, 100),
        scoreRegion = CalRect(0, 0, 10, 10),
        wicketRegion = CalRect(90, 90, 100, 100),
        meterRegion = meterRegion
    )

    private fun snapshot(
        score: Int = 0,
        wickets: Int = 0,
        balls: Int = 0,
        lastSix: List<BallOutcome> = emptyList(),
        ballsSinceWicket: Int = 0
    ) = GameState.Snapshot(score, wickets, balls, lastSix, ballsSinceWicket)

    @Test
    fun extractReturnsSixteenFiniteValues() {
        val out = FeatureExtractor().extract(frame(), calibration(), snapshot())
        assertEquals(FeatureExtractor.FEATURE_COUNT, out.size)
        for (value in out) {
            assertTrue("feature should be finite: $value", value.isFinite())
        }
    }

    @Test
    fun blackFrameHasNoMeterAndNoBall() {
        val out = FeatureExtractor().extract(frame(), calibration(), snapshot())
        assertEquals(0f, out[0], 1e-6f)
        assertEquals(0f, out[1], 1e-6f)
        assertEquals(0f, out[2], 1e-6f)
        assertEquals(0f, out[3], 1e-6f)
        assertEquals(-1f, out[4], 1e-6f)
        assertEquals(-1f, out[5], 1e-6f)
        assertEquals(0f, out[6], 1e-6f)
        assertEquals(0f, out[7], 1e-6f)
    }

    @Test
    fun meterRegionProducesColourAndPosition() {
        val image = frame { x, y ->
            if (x in 50 until 60 && y in 5 until 15) intArrayOf(255, 0, 0) else null
        }
        val out = FeatureExtractor().extract(image, calibration(), snapshot())

        assertEquals(0.54f, out[0], 0.05f)
        assertEquals(1f, out[1], 1e-3f)
        assertEquals(0f, out[2], 1e-3f)
        assertEquals(0f, out[3], 1e-3f)
    }

    @Test
    fun ballIsBrightestLowSaturationPixel() {
        val image = frame { x, y ->
            if (x in 70 until 78 && y in 60 until 68) intArrayOf(255, 255, 255) else null
        }
        val out = FeatureExtractor().extract(image, calibration(), snapshot())

        assertEquals(0.70f, out[4], 0.05f)
        assertEquals(0.60f, out[5], 0.05f)
    }

    @Test
    fun ballDeltaTracksMovement() {
        val extractor = FeatureExtractor()
        val first = frame { x, y ->
            if (x in 20 until 28 && y in 60 until 68) intArrayOf(255, 255, 255) else null
        }
        extractor.extract(first, calibration(), snapshot())

        val second = frame { x, y ->
            if (x in 60 until 68 && y in 60 until 68) intArrayOf(255, 255, 255) else null
        }
        val out = extractor.extract(second, calibration(), snapshot())

        assertTrue("dx should be clearly positive: ${out[6]}", out[6] > 0.3f)
        assertEquals(0f, out[7], 0.05f)
    }

    @Test
    fun historyAndScoreFeaturesMapCorrectly() {
        val last = listOf(BallOutcome(shot = 9, runs = 6, wicket = false, timingErrorMs = 0))
        val out = FeatureExtractor().extract(
            frame(),
            calibration(),
            snapshot(score = 100, wickets = 5, balls = 30, lastSix = last, ballsSinceWicket = 12)
        )

        assertEquals(1f, out[8], 1e-4f)
        assertEquals(1f, out[9], 1e-4f)
        assertEquals(0f, out[10], 1e-4f)
        assertEquals(0.5f, out[11], 1e-4f)
        assertEquals(0.5f, out[12], 1e-4f)
        assertEquals(0.25f, out[13], 1e-4f)
        assertEquals(1f, out[14], 1e-4f)
        assertEquals(0.4f, out[15], 1e-4f)
    }

    @Test
    fun wicketFlagIsOne() {
        val last = listOf(BallOutcome(shot = 2, runs = 0, wicket = true, timingErrorMs = 0))
        val out = FeatureExtractor().extract(
            frame(),
            calibration(),
            snapshot(lastSix = last)
        )
        assertEquals(1f, out[10], 1e-4f)
    }

    @Test
    fun resetClearsBallHistory() {
        val extractor = FeatureExtractor()
        val ball = frame { x, y ->
            if (x in 20 until 28 && y in 60 until 68) intArrayOf(255, 255, 255) else null
        }
        extractor.extract(ball, calibration(), snapshot())
        extractor.reset()

        val moved = frame { x, y ->
            if (x in 60 until 68 && y in 60 until 68) intArrayOf(255, 255, 255) else null
        }
        val out = extractor.extract(moved, calibration(), snapshot())

        assertEquals(0f, out[6], 1e-4f)
        assertEquals(0f, out[7], 1e-4f)
    }

    @Test
    fun emptyMeterRegionFallsBackToAimTopStrip() {
        val image = frame { x, y ->
            if (x in 40 until 50 && y in 0 until 10) intArrayOf(255, 0, 0) else null
        }
        val out = FeatureExtractor().extract(
            image,
            calibration(meterRegion = CalRect(0, 0, 0, 0)),
            snapshot()
        )

        assertEquals(0.44f, out[0], 0.05f)
        assertEquals(1f, out[1], 1e-3f)
    }
}
