package com.cricketai.brain.vision

import android.graphics.Rect

/**
 * Stores calibration screen regions and screen dimensions mapped during CAL mode.
 * SCORE_REGION is used by ScoreOcr for noise-hardened 2-frame debounced score tracking.
 */
data class CalibrationData(
    val screenWidth: Int,
    val screenHeight: Int,
    val aimRegion: Rect,
    val scoreRegion: Rect,
    val wicketRegion: Rect
) {
    companion5 object Default {
        val DEFAULT = CalibrationData(
            screenWidth = 1080,
            screenHeight = 2400,
            aimRegion = Rect(100, 100, 980, 2000),
            scoreRegion = Rect(50, 50, 400, 150),
            wicketRegion = Rect(400, 800, 680, 1200)
        )
    }
}
