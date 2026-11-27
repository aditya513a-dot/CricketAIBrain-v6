package com.cricketai.brain.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class FramePackerTest {

    private fun put(
        source: ByteArray,
        offset: Int,
        r: Int,
        g: Int,
        b: Int,
        a: Int = 0xFF
    ) {
        source[offset] = r.toByte()
        source[offset + 1] = g.toByte()
        source[offset + 2] = b.toByte()
        source[offset + 3] = a.toByte()
    }

    private fun argb(r: Int, g: Int, b: Int, a: Int = 0xFF): Int =
        (a shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun adoptsUnpaddedRgbaWithoutCopy() {
        val width = 4
        val height = 3
        val stride = width * 4
        val source = ByteArray(stride * height)
        put(source, 1 * stride + 2 * 4, r = 0x11, g = 0x22, b = 0x33)

        val frame = FramePacker.pack(width, height, stride, 4, source, 77L)!!

        assertEquals(width, frame.width)
        assertEquals(height, frame.height)
        assertEquals(stride, frame.rowStride)
        assertEquals(77L, frame.timestampMs)
        assertSame("pixelStride 4 must not copy the buffer", source, frame.pixels)
        assertEquals(argb(0x11, 0x22, 0x33), frame.argbAt(2, 1))
    }

    @Test
    fun keepsRowPaddingFromThePlane() {
        val width = 4
        val height = 2
        val rowStride = 20 // 4 bytes of padding per row
        val source = ByteArray(rowStride * height)
        put(source, 1 * rowStride + 3 * 4, r = 0x44, g = 0x55, b = 0x66)

        val frame = FramePacker.pack(width, height, rowStride, 4, source, 1L)!!

        assertEquals(rowStride, frame.rowStride)
        assertEquals(argb(0x44, 0x55, 0x66), frame.argbAt(3, 1))
        assertEquals(0, frame.argbAt(0, 1))
    }

    @Test
    fun repacksPixelStrideLargerThanFour() {
        val width = 3
        val height = 2
        val rowStride = 18
        val pixelStride = 6
        val source = ByteArray(rowStride * height)
        put(source, 1 * rowStride + 2 * pixelStride, r = 0x77, g = 0x88, b = 0x99)

        val frame = FramePacker.pack(width, height, rowStride, pixelStride, source, 2L)!!

        assertEquals(width * 4, frame.rowStride)
        assertEquals(argb(0x77, 0x88, 0x99), frame.argbAt(2, 1))
        assertEquals(0, frame.argbAt(0, 0))
    }

    @Test
    fun acceptsBufferWithoutTrailingRowPadding() {
        val width = 4
        val height = 2
        val rowStride = 24
        val source = ByteArray(rowStride * (height - 1) + width * 4)

        val frame = FramePacker.pack(width, height, rowStride, 4, source, 3L)

        assertEquals(height, frame!!.height)
    }

    @Test
    fun rejectsMalformedGeometry() {
        assertNull(FramePacker.pack(0, 10, 40, 4, ByteArray(0), 0L))
        assertNull(FramePacker.pack(10, 0, 40, 4, ByteArray(0), 0L))
        assertNull(FramePacker.pack(4, 4, 8, 4, ByteArray(64), 0L))
        assertNull(FramePacker.pack(4, 4, 16, 3, ByteArray(64), 0L))
    }

    @Test
    fun rejectsBufferThatIsTooSmall() {
        assertNull(FramePacker.pack(4, 4, 16, 4, ByteArray(10), 0L))
        // Missing the final row.
        assertNull(FramePacker.pack(4, 4, 16, 4, ByteArray(16 * 3), 0L))
    }
}
