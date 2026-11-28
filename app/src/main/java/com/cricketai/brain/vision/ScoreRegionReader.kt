package com.cricketai.brain.vision

import com.cricketai.brain.agent.GameFrame

/**
 * Lightweight score-region OCR: binarise, segment glyphs, match a 5x7 digit font.
 *
 * Deliberately conservative: anything ambiguous returns `null` and the caller then
 * feeds nothing. A wrong score is far worse than a missing one, because
 * [com.cricketai.brain.agent.RewardDetector] would turn a wrong reading into a
 * false reward and a false weight update.
 *
 * Pure Kotlin (it only reads [GameFrame] bytes) so the whole path is unit tested
 * with synthetic frames. The font and thresholds are first-run defaults: tune them
 * against the real game font on a device.
 */
class ScoreRegionReader(
    private val minContrast: Int = 40,
    private val minInkLuminance: Int = 80,
    private val maxGlyphDistance: Int = 12,
    private val minMatchMargin: Int = 2,
    private val maxDigits: Int = 3
) {

    /**
     * @return the score written in [region], or null when the region is blank,
     *   low-contrast, badly segmented or the glyphs do not match one digit clearly.
     */
    fun read(frame: GameFrame, region: CalRect): Int? {
        val left = region.left.coerceAtLeast(0)
        val top = region.top.coerceAtLeast(0)
        val right = region.right.coerceAtMost(frame.width)
        val bottom = region.bottom.coerceAtMost(frame.height)
        val width = right - left
        val height = bottom - top
        if (width < MIN_REGION_PX || height < MIN_REGION_PX) return null

        // 1) Luminance grid + contrast gate. A dark or flat region has no text.
        val lum = IntArray(width * height)
        var max = 0
        var min = 255
        for (y in 0 until height) {
            for (x in 0 until width) {
                val value = luminance(frame.argbAt(left + x, top + y))
                lum[y * width + x] = value
                if (value > max) max = value
                if (value < min) min = value
            }
        }
        if (max < minInkLuminance) return null
        if (max - min < minContrast) return null

        val threshold = (max + min) / 2

        // 2) Polarity: the glyphs are the minority side of the threshold.
        var bright = 0
        for (value in lum) if (value >= threshold) bright++
        if (bright * 2 == lum.size) return null // exactly half: ambiguous
        val inkIsBright = bright * 2 < lum.size
        val ink: (Int) -> Boolean =
            if (inkIsBright) { value -> value >= threshold } else { value -> value < threshold }

        // 3) Column profile -> glyph runs.
        val columnInk = IntArray(width)
        for (x in 0 until width) {
            var count = 0
            for (y in 0 until height) if (ink(lum[y * width + x])) count++
            columnInk[x] = count
        }

        val runs = ArrayList<IntRange>(maxDigits + 1)
        var start = -1
        for (x in 0 until width) {
            val inked = columnInk[x] > 0
            if (inked && start < 0) start = x
            if (!inked && start >= 0) {
                runs.add(start until x)
                start = -1
            }
        }
        if (start >= 0) runs.add(start until width)
        if (runs.isEmpty()) return null

        // 4) Keep glyph-sized runs, drop noise specks, refuse to guess when two
        //    digits touch (a too-wide run would silently read fewer digits).
        val minGlyphWidth = (height / 12).coerceAtLeast(2)
        val maxGlyphWidth = height.coerceAtLeast(MIN_REGION_PX)
        val glyphs = ArrayList<IntRange>(runs.size)
        for (run in runs) {
            val runWidth = run.last - run.first + 1
            if (runWidth > maxGlyphWidth) return null
            if (runWidth < minGlyphWidth) continue
            glyphs.add(run)
        }
        if (glyphs.isEmpty() || glyphs.size > maxDigits) return null

        // 5) Normalise every glyph to the 5x7 grid and match it.
        val digits = IntArray(glyphs.size)
        for (index in glyphs.indices) {
            val bits = sampleGlyph(lum, width, height, glyphs[index], ink) ?: return null
            digits[index] = matchDigit(bits) ?: return null
        }
        if (digits.size > 1 && digits[0] == 0) return null // "07" is an OCR error

        var value = 0
        for (digit in digits) value = value * 10 + digit
        return value
    }

    // ---------------------------------------------------------------- glyphs

    private fun sampleGlyph(
        lum: IntArray,
        width: Int,
        height: Int,
        columns: IntRange,
        ink: (Int) -> Boolean
    ): IntArray? {
        var top = height
        var bottom = -1
        for (y in 0 until height) {
            for (x in columns) {
                if (ink(lum[y * width + x])) {
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if (bottom < top) return null

        return resample(
            source = lum,
            sourceWidth = width,
            sourceLeft = columns.first,
            sourceTop = top,
            sourceRight = columns.last + 1,
            sourceBottom = bottom + 1,
            ink = ink
        )
    }

    /** Nearest-neighbour resample of a source rectangle into a 5x7 bitmap. */
    private fun resample(
        source: IntArray,
        sourceWidth: Int,
        sourceLeft: Int,
        sourceTop: Int,
        sourceRight: Int,
        sourceBottom: Int,
        ink: (Int) -> Boolean
    ): IntArray {
        val sourceW = sourceRight - sourceLeft
        val sourceH = sourceBottom - sourceTop
        val out = IntArray(GLYPH_W * GLYPH_H)
        for (row in 0 until GLYPH_H) {
            val sy = sourceTop + ((2 * row + 1) * sourceH) / (2 * GLYPH_H)
            for (col in 0 until GLYPH_W) {
                val sx = sourceLeft + ((2 * col + 1) * sourceW) / (2 * GLYPH_W)
                if (ink(source[sy * sourceWidth + sx])) out[row * GLYPH_W + col] = 1
            }
        }
        return out
    }

    private fun matchDigit(bits: IntArray): Int? {
        var bestDigit = -1
        var best = Int.MAX_VALUE
        var second = Int.MAX_VALUE
        for (digit in DIGIT_TEMPLATES.indices) {
            val distance = hamming(bits, DIGIT_TEMPLATES[digit])
            if (distance < best) {
                second = best
                best = distance
                bestDigit = digit
            } else if (distance < second) {
                second = distance
            }
        }
        if (bestDigit < 0 || best > maxGlyphDistance) return null
        // Too close to a second digit means the glyph is unreadable, not a guess.
        if (second - best < minMatchMargin) return null
        return bestDigit
    }

    private fun hamming(a: IntArray, b: IntArray): Int {
        var distance = 0
        for (i in a.indices) if (a[i] != b[i]) distance++
        return distance
    }

    private fun luminance(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (r * 30 + g * 59 + b * 11) / 100
    }

    companion object {
        const val GLYPH_W = 5
        const val GLYPH_H = 7

        private const val MIN_REGION_PX = 6

        /**
         * Raw 5x7 digit font, row-major. Exposed for tests and for on-device font
         * tuning: replace a pattern and every read uses the new shape.
         */
        internal val RAW_DIGITS: Array<String> = arrayOf(
            "01110" + "10001" + "10011" + "10101" + "11001" + "10001" + "01110", // 0
            "00100" + "01100" + "00100" + "00100" + "00100" + "00100" + "01110", // 1
            "01110" + "10001" + "00001" + "00010" + "00100" + "01000" + "11111", // 2
            "11111" + "00010" + "00100" + "00010" + "00001" + "10001" + "01110", // 3
            "00010" + "00110" + "01010" + "10010" + "11111" + "00010" + "00010", // 4
            "11111" + "10000" + "11110" + "00001" + "00001" + "10001" + "01110", // 5
            "00110" + "01000" + "10000" + "11110" + "10001" + "10001" + "01110", // 6
            "11111" + "00001" + "00010" + "00100" + "01000" + "01000" + "01000", // 7
            "01110" + "10001" + "10001" + "01110" + "10001" + "10001" + "01110", // 8
            "01110" + "10001" + "10001" + "01111" + "00001" + "00010" + "01100"  // 9
        )

        /** Templates are bbox-normalised once so a narrow glyph still matches. */
        private val DIGIT_TEMPLATES: Array<IntArray> =
            RAW_DIGITS.map { normalize(bitsOf(it)) }.toTypedArray()

        private fun bitsOf(pattern: String): IntArray =
            IntArray(pattern.length) { if (pattern[it] == '1') 1 else 0 }

        private fun normalize(bits: IntArray): IntArray {
            var minCol = GLYPH_W
            var maxCol = -1
            var minRow = GLYPH_H
            var maxRow = -1
            for (row in 0 until GLYPH_H) {
                for (col in 0 until GLYPH_W) {
                    if (bits[row * GLYPH_W + col] != 0) {
                        if (col < minCol) minCol = col
                        if (col > maxCol) maxCol = col
                        if (row < minRow) minRow = row
                        if (row > maxRow) maxRow = row
                    }
                }
            }
            if (maxCol < 0 || maxRow < 0) return bits

            val sourceW = maxCol - minCol + 1
            val sourceH = maxRow - minRow + 1
            if (sourceW == GLYPH_W && sourceH == GLYPH_H) return bits

            val out = IntArray(GLYPH_W * GLYPH_H)
            for (row in 0 until GLYPH_H) {
                val sy = minRow + ((2 * row + 1) * sourceH) / (2 * GLYPH_H)
                for (col in 0 until GLYPH_W) {
                    val sx = minCol + ((2 * col + 1) * sourceW) / (2 * GLYPH_W)
                    if (bits[sy * GLYPH_W + sx] != 0) out[row * GLYPH_W + col] = 1
                }
            }
            return out
        }
    }
}
