package com.cricketai.brain.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class FrameBusTest {

    private fun frame(value: Byte = 0): GameFrame = GameFrame(
        width = 4,
        height = 2,
        rowStride = 16,
        pixels = ByteArray(16 * 2) { value },
        timestampMs = 1L
    )

    @Test
    fun publishThenLatestReturnsSameFrame() {
        val frame = frame()
        FrameBus.publish(frame)
        assertSame(frame, FrameBus.latest())
    }

    @Test
    fun frameCountIsMonotonic() {
        FrameBus.clear()
        val before = FrameBus.frameCount()
        FrameBus.publish(frame())
        FrameBus.publish(frame())
        assertEquals(before + 2, FrameBus.frameCount())
    }

    @Test
    fun clearDropsTheLatestFrame() {
        FrameBus.publish(frame())
        FrameBus.clear()
        assertNull(FrameBus.latest())
    }

    @Test
    fun newestFrameWins() {
        val older = frame(1)
        val newer = frame(2)
        FrameBus.publish(older)
        FrameBus.publish(newer)
        assertSame(newer, FrameBus.latest())
    }

    @Test
    fun pixelReadRespectsRowStride() {
        val pixels = ByteArray(12)
        // Row 0: pixel 0 at 0..3, pixel 1 at 4..7, 4 bytes of padding at 8..11.
        pixels[0] = 10
        pixels[1] = 20
        pixels[2] = 30
        pixels[3] = -1
        pixels[4] = 40
        pixels[5] = 50
        pixels[6] = 60
        pixels[7] = -1
        val frame = GameFrame(width = 2, height = 1, rowStride = 12, pixels = pixels, timestampMs = 0L)

        assertEquals(10, (frame.argbAt(0, 0) shr 16) and 0xFF)
        assertEquals(20, (frame.argbAt(0, 0) shr 8) and 0xFF)
        assertEquals(30, frame.argbAt(0, 0) and 0xFF)
        assertEquals(40, (frame.argbAt(1, 0) shr 16) and 0xFF)
    }

    @Test
    fun outOfBoundsPixelIsZero() {
        val frame = frame()
        assertEquals(0, frame.argbAt(-1, 0))
        assertEquals(0, frame.argbAt(0, -1))
        assertEquals(0, frame.argbAt(4, 0))
        assertEquals(0, frame.argbAt(0, 2))
    }

    @Test
    fun bufferWithoutTrailingRowPaddingIsAccepted() {
        // Last row may be unpadded on some devices.
        val width = 4
        val height = 2
        val rowStride = 24
        val pixels = ByteArray(rowStride * (height - 1) + width * 4)
        val frame = GameFrame(width, height, rowStride, pixels, 0L)
        assertEquals(width, frame.width)
    }
}
