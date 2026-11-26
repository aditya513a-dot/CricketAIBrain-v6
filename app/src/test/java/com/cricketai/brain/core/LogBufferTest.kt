package com.cricketai.brain.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LogBufferTest {

    @Before
    fun setUp() {
        LogBuffer.clear()
    }

    @After
    fun tearDown() {
        LogBuffer.clear()
    }

    @Test
    fun ringBufferCapsAtMaxLines() {
        repeat(500) { LogBuffer.d("Test", "line $it") }

        val lines = LogBuffer.snapshot()

        assertEquals(LogBuffer.MAX_LINES, 400)
        assertEquals(400, lines.size)
        assertTrue(lines.first().endsWith("line 100"))
        assertTrue(lines.last().endsWith("line 499"))
        assertEquals(100L, LogBuffer.droppedCount())
    }

    @Test
    fun dumpContainsOneLinePerEntry() {
        LogBuffer.i("A", "one")
        LogBuffer.w("B", "two")
        LogBuffer.e("C", "three")

        assertEquals(3, LogBuffer.dump().split("\n").size)
    }

    @Test
    fun clearEmptiesTheBuffer() {
        LogBuffer.d("Test", "something")
        LogBuffer.clear()

        assertTrue(LogBuffer.snapshot().isEmpty())
        assertEquals("", LogBuffer.dump())
        assertEquals(0L, LogBuffer.droppedCount())
    }

    @Test
    fun everyLineCarriesTimestampAndLevel() {
        LogBuffer.d("Vision", "frame ok")

        val line = LogBuffer.snapshot().single()
        assertTrue(line.contains("D/Vision: frame ok"))
        assertTrue(Regex("^\\d{2}:\\d{2}:\\d{2}\\.\\d{3} ").containsMatchIn(line))
    }
}
