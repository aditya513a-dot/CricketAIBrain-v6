package com.cricketai.brain.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoreOcrReaderTest {

    private val calibration = CalibrationData(
        screenWidth = 64,
        screenHeight = 64,
        aimRegion = CalRect(0, 0, 64, 64),
        scoreRegion = OcrTestFrames.scoreRegion(1),
        wicketRegion = CalRect(44, 44, 60, 60)
    )

    // ──────────────────────────────────────────────────────────────────────
    // ScoreRegionReader

    @Test
    fun readsASingleDigit() {
        val reader = ScoreRegionReader()
        val frame = OcrTestFrames.withScore(listOf(7))

        assertEquals(7, reader.read(frame, calibration.scoreRegion))
    }

    @Test
    fun readsTwoDigits() {
        val reader = ScoreRegionReader()
        val frame = OcrTestFrames.withScore(listOf(1, 2))
        val region = OcrTestFrames.scoreRegion(2)

        assertEquals(12, reader.read(frame, region))
    }

    @Test
    fun blankRegionIsUnreadable() {
        val reader = ScoreRegionReader()

        assertNull(reader.read(OcrTestFrames.blank(), calibration.scoreRegion))
    }

    @Test
    fun oversizedBlobIsRejectedInsteadOfGuessed() {
        val reader = ScoreRegionReader()
        // Wide, low ink: keeps the glyph minority but cannot be one digit.
        val frame = OcrTestFrames.fill(OcrTestFrames.blank(), CalRect(6, 6, 26, 10))
        val region = CalRect(4, 4, 44, 22)

        assertNull(reader.read(frame, region))
    }

    // ──────────────────────────────────────────────────────────────────────
    // FrameOcrFeeder cadence + null guard

    @Test
    fun feederOnlyReadsEveryNthFrame() {
        val feeder = FrameOcrFeeder(scoreEveryNFrames = 3, wicketEveryNFrames = 3)
        val frame = OcrTestFrames.withScore(listOf(4))

        assertNull(feeder.observe(frame, calibration).score)
        assertNull(feeder.observe(frame, calibration).score)
        assertEquals(4, feeder.observe(frame, calibration).score)
    }

    @Test
    fun feederNeverFeedsAnUnreadableScore() {
        val feeder = FrameOcrFeeder(scoreEveryNFrames = 1, wicketEveryNFrames = 1)

        val observation = feeder.observe(OcrTestFrames.blank(), calibration)

        assertNull(observation.score)
        // The wicket region is valid and calm, so it reports false, not null.
        assertFalse(observation.wicketVisible!!)
    }

    // ──────────────────────────────────────────────────────────────────────
    // WicketRegionReader

    @Test
    fun wicketReaderLearnsTheCalmBaselineFirst() {
        val reader = WicketRegionReader()
        val calm = OcrTestFrames.blank()
        val bright = OcrTestFrames.brighten(calm, calibration.wicketRegion)

        assertFalse(reader.isWicketVisible(calm, calibration.wicketRegion)!!)
        assertTrue(reader.isWicketVisible(bright, calibration.wicketRegion)!!)
    }

    @Test
    fun wicketReaderReturnsNullForAnInvalidRegion() {
        val reader = WicketRegionReader()

        assertNull(reader.isWicketVisible(OcrTestFrames.blank(), CalRect(0, 0, 0, 0)))
    }

    @Test
    fun wicketReaderResetForgetsTheBaseline() {
        val reader = WicketRegionReader()
        val calm = OcrTestFrames.blank()
        val bright = OcrTestFrames.brighten(calm, calibration.wicketRegion)

        assertFalse(reader.isWicketVisible(calm, calibration.wicketRegion)!!)
        reader.reset()
        // The bright frame is the new baseline, so it is calm again.
        assertFalse(reader.isWicketVisible(bright, calibration.wicketRegion)!!)
        assertNotNull(reader.brightFraction(bright, calibration.wicketRegion))
    }
}
