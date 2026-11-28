package com.cricketai.brain.vision

import com.cricketai.brain.agent.GameFrame

/**
 * Wicket-region detector.
 *
 * A wicket is announced by a bright overlay/banner appearing over the stumps area,
 * so the signal used here is "the fraction of very bright pixels jumped above the
 * calm baseline". The first frame of a session defines that baseline, which keeps a
 * permanently bright scoreboard from firing a wicket on every ball.
 *
 * Two-frame persistence and the -50 penalty stay in
 * [com.cricketai.brain.agent.RewardDetector]; this class only reports what it sees.
 */
class WicketRegionReader(
    private val luminanceThreshold: Int = 200,
    private val minDelta: Float = 0.05f
) {

    private var baseline: Float? = null

    /** Forgets the baseline so the next frame re-learns the calm state. */
    fun reset() {
        baseline = null
    }

    /**
     * @return true when a bright banner is above the calm baseline, false on a calm
     *   frame, or null when the region is unusable. Callers must skip [null] instead
     *   of treating it as "no wicket" so a broken calibration cannot feed the
     *   detector a stream of false readings.
     */
    fun isWicketVisible(frame: GameFrame, region: CalRect): Boolean? {
        val fraction = brightFraction(frame, region) ?: return null
        val calm = baseline
        if (calm == null) {
            baseline = fraction
            return false
        }
        return fraction - calm >= minDelta
    }

    /** Fraction of bright pixels in [region], or null for an invalid region. */
    fun brightFraction(frame: GameFrame, region: CalRect): Float? {
        val left = region.left.coerceAtLeast(0)
        val top = region.top.coerceAtLeast(0)
        val right = region.right.coerceAtMost(frame.width)
        val bottom = region.bottom.coerceAtMost(frame.height)
        val width = right - left
        val height = bottom - top
        if (width <= 0 || height <= 0) return null

        var bright = 0
        val total = width * height
        for (y in top until bottom) {
            for (x in left until right) {
                val argb = frame.argbAt(x, y)
                val r = (argb shr 16) and 0xFF
                val g = (argb shr 8) and 0xFF
                val b = argb and 0xFF
                val luminance = (r * 30 + g * 59 + b * 11) / 100
                if (luminance >= luminanceThreshold) bright++
            }
        }
        return bright.toFloat() / total
    }
}
