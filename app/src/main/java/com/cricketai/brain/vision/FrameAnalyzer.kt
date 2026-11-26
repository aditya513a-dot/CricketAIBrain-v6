package com.cricketai.brain.vision

/**
 * Hard Rule R4 implementation: VirtualDisplay is recreated only when width or height
 * change by > 8 px AND >= 2 seconds have passed since the last recreate.
 *
 * Isolated as a pure Kotlin class so it can be rigorously unit tested without Android framework dependencies.
 */
class VirtualDisplayThrottle(
    private val minPixelDelta: Int = 8,
    private val minTimeDeltaMs: Long = 2000L
) {
    private var lastWidth = -1
    private var lastHeight = -1
    private var lastRecreateTimeMs = 0L

    fun shouldRecreate(newWidth: Int, newHeight: Int, currentTimeMs: Long = System.currentTimeMillis()): Boolean {
        if (lastWidth < 0 || lastHeight < 0) {
            lastWidth = newWidth
            lastHeight = newHeight
            lastRecreateTimeMs = currentTimeMs
            return true
        }

        val widthDiff = kotlin.math.abs(newWidth - lastWidth)
        val heightDiff = kotlin.math.abs(newHeight - lastHeight)
        val timeDiff = currentTimeMs - lastRecreateTimeMs

        val sizeChangedSignificantly = widthDiff > minPixelDelta || heightDiff > minPixelDelta
        val timeElapsedEnough = timeDiff >= minTimeDeltaMs

        if (sizeChangedSignificantly && timeElapsedEnough) {
            lastWidth = newWidth
            lastHeight = newHeight
            lastRecreateTimeMs = currentTimeMs
            return true
        }

        return false
    }

    fun reset() {
        lastWidth = -1
        lastHeight = -1
        lastRecreateTimeMs = 0L
    }
}
