package com.cricketai.brain.vision

/**
 * Geometry for the single VirtualDisplay.
 *
 * A hardcoded 1080x2400 capture size is wrong on every other device: calibration
 * rects are stored in real screen pixels, so a mismatched capture size silently
 * shifts every feature the brain reads. Invalid or missing metrics fall back to
 * the last known safe values instead of crashing the service.
 */
data class VisionDisplaySpec(
    val width: Int,
    val height: Int,
    val densityDpi: Int
) {
    companion object {
        /** Below this a VirtualDisplay is not a usable screen mirror. */
        const val MIN_SIZE = 320

        /** Above this the frame buffer cost explodes on low-end devices. */
        const val MAX_SIZE = 4096

        const val MIN_DENSITY = 120
        const val MAX_DENSITY = 640

        /** Last-resort values when the platform reports nothing usable. */
        val FALLBACK = VisionDisplaySpec(width = 1080, height = 2400, densityDpi = 420)

        /**
         * Clamps platform metrics into a sane capture size. Each field falls back
         * independently so one bad value cannot discard the other two.
         */
        fun resolve(screenWidth: Int, screenHeight: Int, densityDpi: Int): VisionDisplaySpec =
            VisionDisplaySpec(
                width = screenWidth.takeIf { it in MIN_SIZE..MAX_SIZE } ?: FALLBACK.width,
                height = screenHeight.takeIf { it in MIN_SIZE..MAX_SIZE } ?: FALLBACK.height,
                densityDpi = densityDpi.takeIf { it in MIN_DENSITY..MAX_DENSITY } ?: FALLBACK.densityDpi
            )
    }
}
