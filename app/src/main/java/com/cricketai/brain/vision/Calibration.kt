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
    val meterRegion: CalRect = CalRect(0, 0, 0, 0),

    /** Calibrated centre of the physical BTN_A button; null when CAL skipped it. */
    val buttonA: CalRect? = null,

    /** Calibrated centre of the physical BTN_B button; null when CAL skipped it. */
    val buttonB: CalRect? = null,

    /** Calibrated centre of the physical BTN_X button; null when CAL skipped it. */
    val buttonX: CalRect? = null,

    /** Calibrated centre of the physical BTN_Y button; null when CAL skipped it. */
    val buttonY: CalRect? = null,

    /** Calibrated AIM-stick line centre; null when CAL skipped it. */
    val aimStick: CalRect? = null
) {
    /**
     * Calibrated tap point for a batting shot button (2 -> BTN_A, 3 -> BTN_B,
     * 4 -> BTN_X, 5 -> BTN_Y). Lofted shots (6..9) have no physical button and
     * return null; the caller aims through the AIM stick instead.
     */
    fun buttonRectFor(shot: Int): CalRect? = when (shot) {
        2 -> buttonA
        3 -> buttonB
        4 -> buttonX
        5 -> buttonY
        else -> null
    }

    /** Persists every region so AgentLoop can rebuild the same geometry. */
    fun saveToPrefs(prefs: Prefs) {
        prefs.putInt(KEY_SCREEN_WIDTH, screenWidth)
        prefs.putInt(KEY_SCREEN_HEIGHT, screenHeight)
        writeRect(prefs, PREFIX_AIM, aimRegion)
        writeRect(prefs, PREFIX_SCORE, scoreRegion)
        writeRect(prefs, PREFIX_WICKET, wicketRegion)
        writeRect(prefs, PREFIX_METER, meterRegion)
        buttonA?.let { writeRect(prefs, PREFIX_BUTTON_A, it) }
        buttonB?.let { writeRect(prefs, PREFIX_BUTTON_B, it) }
        buttonX?.let { writeRect(prefs, PREFIX_BUTTON_X, it) }
        buttonY?.let { writeRect(prefs, PREFIX_BUTTON_Y, it) }
        aimStick?.let { writeRect(prefs, PREFIX_AIM_STICK, it) }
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
            meterRegion = readRect(prefs, PREFIX_METER, CalRect(0, 0, 0, 0)),
            buttonA = readOptionalRect(prefs, PREFIX_BUTTON_A),
            buttonB = readOptionalRect(prefs, PREFIX_BUTTON_B),
            buttonX = readOptionalRect(prefs, PREFIX_BUTTON_X),
            buttonY = readOptionalRect(prefs, PREFIX_BUTTON_Y),
            aimStick = readOptionalRect(prefs, PREFIX_AIM_STICK)
        )

        /** @return true when CAL has saved at least the aim region. */
        fun isCalibrated(prefs: Prefs): Boolean = prefs.contains("${PREFIX_AIM}_l")

        const val PREFIX_BUTTON_A = "cal_button_a"
        const val PREFIX_BUTTON_B = "cal_button_b"
        const val PREFIX_BUTTON_X = "cal_button_x"
        const val PREFIX_BUTTON_Y = "cal_button_y"
        const val PREFIX_AIM_STICK = "cal_aim_stick"

        /**
         * Default button rect inside the bottom band of the aim region; used when
         * CAL skipped the button-capture steps so the app still has sane positions.
         */
        fun defaultButtonRect(aim: CalRect, column: Int): CalRect {
            val width = (aim.right - aim.left).coerceAtLeast(60)
            val height = (aim.bottom - aim.top).coerceAtLeast(60)
            val bandTop = aim.top + (height * 60) / 100
            val usableHeight = (aim.bottom - bandTop - 24).coerceAtLeast(40)
            val cellWidth = width / 4
            val cellHeight = usableHeight / 2
            val columnIndex = column.coerceIn(0, 3)
            val left = aim.left + columnIndex * cellWidth + 10
            val top = bandTop + 10
            val right = (left + cellWidth - 10).coerceAtLeast(left + 10)
            val bottom = (top + cellHeight - 10).coerceAtLeast(top + 10)
            return CalRect(left, top, right, bottom)
        }

        /** Shot code -> button column (2=BTN_A, 3=BTN_B, 4=BTN_X, 5=BTN_Y). */
        fun defaultButtonColumn(shot: Int): Int = when (shot) {
            2 -> 0
            3 -> 1
            4 -> 2
            5 -> 3
            else -> 0
        }

        /** Default AIM-stick centre = centre of the aim region. */
        fun defaultAimStick(aim: CalRect): CalRect {
            val cx = (aim.left + aim.right) / 2
            val cy = (aim.top + aim.bottom) / 2
            return CalRect(cx, cy, cx, cy)
        }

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

        /** Optional rect: absent keys stay null so a save/load round trip is lossless. */
        private fun readOptionalRect(prefs: Prefs, prefix: String): CalRect? {
            if (!prefs.contains("${prefix}_l")) return null
            return readRect(prefs, prefix, CalibrationData.Default.defaultButtonRect(DEFAULT.aimRegion, 0))
        }
    }
}
