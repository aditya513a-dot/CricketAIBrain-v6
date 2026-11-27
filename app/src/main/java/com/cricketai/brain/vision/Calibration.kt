package com.cricketai.brain.vision

import android.graphics.Rect
import com.cricketai.brain.core.Prefs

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
 * SCORE_REGION feeds the noise-hardened reward detector; the meter region is
 * optional and falls back to the top band of the aim region when empty.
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
    /** Persists every region so AgentLoop can rebuild the same geometry. */
    fun saveToPrefs(prefs: Prefs) {
        prefs.putInt(KEY_SCREEN_WIDTH, screenWidth)
        prefs.putInt(KEY_SCREEN_HEIGHT, screenHeight)
        writeRect(prefs, PREFIX_AIM, aimRegion)
        writeRect(prefs, PREFIX_SCORE, scoreRegion)
        writeRect(prefs, PREFIX_WICKET, wicketRegion)
        writeRect(prefs, PREFIX_METER, meterRegion)
    }

    companion object Default {
        val DEFAULT = CalibrationData(
            screenWidth = 1080,
            screenHeight = 2400,
            aimRegion = CalRect(100, 100, 980, 2000),
            scoreRegion = CalRect(50, 50, 400, 150),
            wicketRegion = CalRect(400, 800, 680, 1200)
        )

        const val KEY_SCREEN_WIDTH = "cal_screen_w"
        const val KEY_SCREEN_HEIGHT = "cal_screen_h"

        const val PREFIX_AIM = "cal_aim"
        const val PREFIX_SCORE = "cal_score"
        const val PREFIX_WICKET = "cal_wicket"
        const val PREFIX_METER = "cal_meter"

        /** Loads a saved calibration, falling back to [DEFAULT] region by region. */
        fun fromPrefs(prefs: Prefs): CalibrationData = CalibrationData(
            screenWidth = prefs.getInt(KEY_SCREEN_WIDTH, DEFAULT.screenWidth),
            screenHeight = prefs.getInt(KEY_SCREEN_HEIGHT, DEFAULT.screenHeight),
            aimRegion = readRect(prefs, PREFIX_AIM, DEFAULT.aimRegion),
            scoreRegion = readRect(prefs, PREFIX_SCORE, DEFAULT.scoreRegion),
            wicketRegion = readRect(prefs, PREFIX_WICKET, DEFAULT.wicketRegion),
            meterRegion = readRect(prefs, PREFIX_METER, CalRect(0, 0, 0, 0))
        )

        /** @return true when CAL has saved at least the aim region. */
        fun isCalibrated(prefs: Prefs): Boolean = prefs.contains("${PREFIX_AIM}_l")

        private fun writeRect(prefs: Prefs, prefix: String, rect: CalRect) {
            prefs.putInt("${prefix}_l", rect.left)
            prefs.putInt("${prefix}_t", rect.top)
            prefs.putInt("${prefix}_r", rect.right)
            prefs.putInt("${prefix}_b", rect.bottom)
        }

        private fun readRect(prefs: Prefs, prefix: String, fallback: CalRect): CalRect {
            if (!prefs.contains("${prefix}_l")) return fallback
            return CalRect(
                left = prefs.getInt("${prefix}_l", fallback.left),
                top = prefs.getInt("${prefix}_t", fallback.top),
                right = prefs.getInt("${prefix}_r", fallback.right),
                bottom = prefs.getInt("${prefix}_b", fallback.bottom)
            )
        }
    }
}
