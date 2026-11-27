package com.cricketai.brain.vision

import android.graphics.Rect

/**
 * Pure Kotlin data class representing a bounding box, fully testable in JVM unit tests
 * without depending on Android framework stubs (android.graphics.Rect).
 */
data class CalRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    fun toAndroidRect(): Rect = Rect(left, top, right, bottom)

    companion object {
        fun fromAndroidRect(r: Rect): CalRect = CalRect(r.left, r.top, r.right, r.bottom)
    }
}

/**
 * Stores calibration screen regions and screen dimensions mapped during CAL mode.
 * SCORE_REGION is used by ScoreOcr for noise-hardened 2-frame debounced score tracking.
 */
data class CalibrationData(
    val screenWidth: Int,
    val screenHeight: Int,
    val aimRegion: CalRect,
    val scoreRegion: CalRect,
    val wicketRegion: CalRect,
    /**
     * Meter strip used by FeatureExtractor. An empty rect (0,0,0,0) means
     * "derive it from the top band of [aimRegion]" so older calibration data
     * keeps working.
     */
    val meterRegion: CalRect = CalRect(0, 0, 0, 0)
) {
    companion object Default {
        val DEFAULT = CalibrationData(
            screenWidth = 1080,
            screenHeight = 2400,
            aimRegion = CalRect(100, 100, 980, 2000),
            scoreRegion = CalRect(50, 50, 400, 150),
            wicketRegion = CalRect(400, 800, 680, 1200)
        )
    }
}
