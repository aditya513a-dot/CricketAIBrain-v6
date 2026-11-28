package com.cricketai.brain.vision

import com.cricketai.brain.agent.GameFrame

/**
 * Synthetic frames for the OCR tests.
 *
 * Digits are drawn from [ScoreRegionReader.RAW_DIGITS] at an integer scale, which
 * keeps the reader's bbox-normalised 5x7 matching deterministic.
 */
object OcrTestFrames {

    const val SCALE = 2
    const val AT_X = 6
    const val AT_Y = 6

    fun blank(width: Int = 64, height: Int = 64): GameFrame =
        GameFrame(width, height, width * 4, ByteArray(width * 4 * height), 0L)

    /** Black frame with [digits] painted in white at [atX], [atY]. */
    fun withScore(
        digits: List<Int>,
        width: Int = 64,
        height: Int = 64,
        atX: Int = AT_X,
        atY: Int = AT_Y,
        scale: Int = SCALE
    ): GameFrame {
        val pixels = ByteArray(width * 4 * height)
        var x0 = atX
        for (digit in digits) {
            val pattern = ScoreRegionReader.RAW_DIGITS[digit]
            for (row in 0 until 7) {
                for (col in 0 until 5) {
                    if (pattern[row * 5 + col] != '1') continue
                    for (dy in 0 until scale) {
                        for (dx in 0 until scale) {
                            setWhite(pixels, width, height, x0 + col * scale + dx, atY + row * scale + dy)
                        }
                    }
                }
            }
            x0 += 5 * scale + scale
        }
        return GameFrame(width, height, width * 4, pixels, 0L)
    }

    /** Region that tightly wraps [digitCount] digits drawn by [withScore]. */
    fun scoreRegion(
        digitCount: Int,
        atX: Int = AT_X,
        atY: Int = AT_Y,
        scale: Int = SCALE
    ): CalRect {
        val contentRight = atX + digitCount * 5 * scale + (digitCount - 1) * scale
        return CalRect(
            left = atX - scale,
            top = atY - scale,
            right = contentRight + scale,
            bottom = atY + 7 * scale + scale
        )
    }

    /** Copy of [frame] with every pixel of [region] painted white. */
    fun brighten(frame: GameFrame, region: CalRect): GameFrame {
        val pixels = frame.pixels.copyOf()
        for (y in region.top until region.bottom) {
            for (x in region.left until region.right) {
                setWhite(pixels, frame.width, frame.height, x, y)
            }
        }
        return frame.copy(pixels = pixels)
    }

    /** Copy of [frame] with an arbitrary white rectangle (used for noise cases). */
    fun fill(frame: GameFrame, region: CalRect): GameFrame = brighten(frame, region)

    private fun setWhite(pixels: ByteArray, width: Int, height: Int, x: Int, y: Int) {
        if (x < 0 || y < 0 || x >= width || y >= height) return
        val offset = y * width * 4 + x * 4
        pixels[offset] = 0xFF.toByte()
        pixels[offset + 1] = 0xFF.toByte()
        pixels[offset + 2] = 0xFF.toByte()
        pixels[offset + 3] = 0xFF.toByte()
    }
}
