package com.cricketai.brain.agent

import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * One captured RGBA_8888 frame.
 *
 * Pure data on purpose: VisionEngine (Android) publishes it, AgentLoop reads it,
 * and JVM unit tests can build synthetic frames without android.media.Image.
 */
data class GameFrame(
    val width: Int,
    val height: Int,
    /** Bytes per pixel row; usually width * 4 but devices may pad rows. */
    val rowStride: Int,
    /** Raw RGBA_8888 bytes, R first. */
    val pixels: ByteArray,
    val timestampMs: Long
) {
    init {
        require(width > 0) { "width must be positive" }
        require(height > 0) { "height must be positive" }
        require(rowStride >= width * 4) { "rowStride must fit one pixel row" }
        // Some devices omit the trailing row padding, so only the last visible
        // pixel is required to be present.
        require(pixels.size >= rowStride * (height - 1) + width * 4) {
            "pixel buffer too small for ${width}x$height with rowStride $rowStride"
        }
    }

    /** Packed 0xAARRGGBB pixel, or 0 when the coordinate is outside the frame. */
    fun argbAt(x: Int, y: Int): Int {
        if (x < 0 || y < 0 || x >= width || y >= height) return 0
        val offset = y * rowStride + x * 4
        if (offset + 3 >= pixels.size) return 0
        val r = pixels[offset].toInt() and 0xFF
        val g = pixels[offset + 1].toInt() and 0xFF
        val b = pixels[offset + 2].toInt() and 0xFF
        val a = pixels[offset + 3].toInt() and 0xFF
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }
}

/**
 * Single-slot hand-off between the vision thread and the agent thread.
 *
 * Only the newest frame matters for a 30 FPS decision loop, so an older frame is
 * dropped instead of queued (no unbounded backlog, no allocation churn).
 */
object FrameBus {

    private val latest = AtomicReference<GameFrame?>(null)
    private val framesSeen = AtomicLong(0L)

    fun publish(frame: GameFrame) {
        latest.set(frame)
        framesSeen.incrementAndGet()
    }

    fun latest(): GameFrame? = latest.get()

    /** Drops the current frame (mode change / cleanup). [frameCount] stays monotonic. */
    fun clear() {
        latest.set(null)
    }

    fun frameCount(): Long = framesSeen.get()
}

/**
 * Converts one `android.media.Image` plane into a [GameFrame].
 *
 * Pure Kotlin so row padding and unusual pixel strides are covered by JVM tests.
 * When [pixelStride] is already 4 the source array is adopted without a copy
 * (the caller must not reuse it); other strides are repacked into a tight
 * RGBA_8888 buffer.
 *
 * @return null for malformed geometry or a buffer that is too small.
 */
object FramePacker {

    fun pack(
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
        source: ByteArray,
        timestampMs: Long
    ): GameFrame? {
        if (width <= 0 || height <= 0) return null
        if (pixelStride < 4 || rowStride < width * pixelStride) return null
        if (source.size < rowStride * (height - 1) + width * pixelStride) return null

        if (pixelStride == 4) {
            return GameFrame(width, height, rowStride, source, timestampMs)
        }

        val packedStride = width * 4
        val packed = ByteArray(packedStride * height)
        for (y in 0 until height) {
            val sourceRow = y * rowStride
            val targetRow = y * packedStride
            for (x in 0 until width) {
                val src = sourceRow + x * pixelStride
                val dst = targetRow + x * 4
                packed[dst] = source[src]
                packed[dst + 1] = source[src + 1]
                packed[dst + 2] = source[src + 2]
                packed[dst + 3] = source[src + 3]
            }
        }
        return GameFrame(width, height, packedStride, packed, timestampMs)
    }
}
