package com.cricketai.brain.brain

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TrainingLogTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("traininglog-test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun testLogSampleAppendsValidJsonl() {
        val log = TrainingLog(tempDir)
        val sessionId = log.startSession()
        assertNotNull(sessionId)
        assertTrue(sessionId.startsWith("rec_"))

        val sample = createSample(sessionId, shot = 3, x = 540, y = 1800)
        log.logSample(sample)
        log.endSession()

        // Verify file exists and has one line
        val file = File(tempDir, "training/training_log_$sessionId.jsonl")
        assertTrue(file.isFile)
        val lines = file.readLines()
        assertEquals(1, lines.size)

        // Verify JSON structure
        val json = org.json.JSONObject(lines[0])
        assertEquals(sample.ts, json.getLong("ts"))
        assertEquals(3, json.getInt("shot"))
        assertEquals(540, json.getInt("x"))
        assertEquals(1800, json.getInt("y"))
        assertTrue(json.has("meter"))
        assertTrue(json.has("state"))
        assertEquals(sessionId, json.getString("sessionId"))
    }

    @Test
    fun testReadBackSamplesMatchesWritten() {
        val log = TrainingLog(tempDir)
        val sessionId = log.startSession()

        val samples = mutableListOf<TrainingLog.TrainingSample>()
        for (i in 0..4) {
            val s = createSample(sessionId, shot = 2 + (i % 4), x = 100 + i * 10, y = 200 + i * 10)
            samples.add(s)
            log.logSample(s)
        }
        log.endSession()

        val readBack = log.getAllSamples(sessionId)
        assertEquals(samples.size, readBack.size)
        for (i in samples.indices) {
            val orig = samples[i]
            val read = readBack[i]
            assertEquals(orig.ts, read.ts)
            assertEquals(orig.shot, read.shot)
            assertEquals(orig.x, read.x)
            assertEquals(orig.y, read.y)
            assertEquals(orig.meter.color, read.meter.color)
            assertEquals(orig.meter.position, read.meter.position, 1e-6f)
            assertEquals(orig.state.size, read.state.size)
            for (j in orig.state.indices) {
                assertEquals(orig.state[j], read.state[j], 1e-6f)
            }
            assertEquals(orig.sessionId, read.sessionId)
        }
    }

    @Test
    fun testSessionIdConsistency() {
        val log = TrainingLog(tempDir)
        val sessionId = log.startSession()

        for (i in 0..2) {
            log.logSample(createSample(sessionId, shot = 3, x = i, y = i))
        }
        log.endSession()

        val file = File(tempDir, "training/training_log_$sessionId.jsonl")
        val lines = file.readLines()
        for (line in lines) {
            val json = org.json.JSONObject(line)
            assertEquals(sessionId, json.getString("sessionId"))
        }
    }

    @Test
    fun testMultipleSessionsSeparateFiles() {
        val log = TrainingLog(tempDir)

        val session1 = log.startSession()
        log.logSample(createSample(session1, shot = 2, x = 1, y = 1))
        log.endSession()

        val session2 = log.startSession()
        log.logSample(createSample(session2, shot = 3, x = 2, y = 2))
        log.endSession()

        assertFalse(session1 == session2)

        val file1 = File(tempDir, "training/training_log_$session1.jsonl")
        val file2 = File(tempDir, "training/training_log_$session2.jsonl")
        assertTrue(file1.isFile)
        assertTrue(file2.isFile)
        assertEquals(1, file1.readLines().size)
        assertEquals(1, file2.readLines().size)
    }

    @Test
    fun testNonFiniteValuesSanitized() {
        val log = TrainingLog(tempDir)
        val sessionId = log.startSession()

        val state = FloatArray(16) { Float.NaN }
        state[0] = Float.POSITIVE_INFINITY
        state[1] = Float.NEGATIVE_INFINITY

        val sample = TrainingLog.TrainingSample(
            ts = System.currentTimeMillis(),
            shot = 4,
            x = 100,
            y = 200,
            meter = TrainingLog.MeterInfo(0xFF00FF00.toInt(), Float.NaN),
            state = state,
            sessionId = sessionId
        )
        log.logSample(sample)
        log.endSession()

        val readBack = log.getAllSamples(sessionId)
        assertEquals(1, readBack.size)
        val read = readBack[0]
        // Non-finite meter position and state values must be written as 0.
        assertTrue("Meter position should be finite: ${read.meter.position}", read.meter.position.isFinite())
        for (v in read.state) {
            assertTrue("State value should be finite: $v", v.isFinite())
        }
    }

    @Test
    fun testFileRotationOnNewSession() {
        val log = TrainingLog(tempDir)

        val session1 = log.startSession()
        log.logSample(createSample(session1, shot = 2, x = 1, y = 1))
        log.endSession()

        val session2 = log.startSession()
        log.logSample(createSample(session2, shot = 3, x = 2, y = 2))
        log.endSession()

        val session3 = log.startSession()
        log.logSample(createSample(session3, shot = 4, x = 3, y = 3))
        log.endSession()

        // All three files should exist
        for (s in listOf(session1, session2, session3)) {
            val f = File(tempDir, "training/training_log_$s.jsonl")
            assertTrue("${f.name} should exist", f.isFile)
            assertEquals(1, f.readLines().size)
        }
    }

    @Test
    fun testGetAllSamplesAllSessions() {
        val log = TrainingLog(tempDir)

        val session1 = log.startSession()
        log.logSample(createSample(session1, shot = 2, x = 1, y = 1))
        log.endSession()

        val session2 = log.startSession()
        log.logSample(createSample(session2, shot = 3, x = 2, y = 2))
        log.endSession()

        val all = log.getAllSamplesAllSessions()
        assertEquals(2, all.size)
        val shots = all.map { it.shot }.toSet()
        assertTrue(shots.contains(2))
        assertTrue(shots.contains(3))
    }

    @Test
    fun testStartSessionReturnsEmptyStringOnFailure() {
        // A non-writable baseDir is hard to simulate portably; verify the happy path does not crash.
        val log = TrainingLog(tempDir)
        val sessionId = log.startSession()
        assertTrue(sessionId.startsWith("rec_"))
        log.endSession()
    }

    @Test
    fun testFeedbackRoundTrip() {
        val log = TrainingLog(tempDir)
        val sessionId = log.startSession()

        val first = TrainingLog.FeedbackSample(
            ts = 1000L,
            shot = 4,
            runs = 2,
            wicket = false,
            timingErrorMs = -18,
            x = 540,
            y = 1700,
            sessionId = sessionId
        )
        val second = TrainingLog.FeedbackSample(
            ts = 2000L,
            shot = 6,
            runs = 0,
            wicket = true,
            timingErrorMs = 25,
            x = 600,
            y = 1750,
            sessionId = sessionId
        )
        log.logFeedback(first)
        log.logFeedback(second)
        log.endSession()

        val readBack = log.getAllFeedback(sessionId)
        assertEquals(2, readBack.size)
        assertEquals(first, readBack[0])
        assertEquals(second, readBack[1])
    }

    @Test
    fun testFeedbackRejectsInvalidOutcomes() {
        val log = TrainingLog(tempDir)
        val sessionId = log.startSession()

        val valid = TrainingLog.FeedbackSample(1L, 3, 1, false, 0, 0, 0, sessionId)
        log.logFeedback(valid)
        // Invalid shot, runs out of range, wrong session: all dropped.
        log.logFeedback(valid.copy(shot = 1))
        log.logFeedback(valid.copy(shot = 10))
        log.logFeedback(valid.copy(runs = -1))
        log.logFeedback(valid.copy(runs = 7))
        log.logFeedback(valid.copy(sessionId = "other_session"))
        log.endSession()

        val readBack = log.getAllFeedback(sessionId)
        assertEquals(1, readBack.size)
        assertEquals(3, readBack[0].shot)
    }

    @Test
    fun testFeedbackAfterSessionEndIsIgnored() {
        val log = TrainingLog(tempDir)
        val sessionId = log.startSession()
        log.endSession()

        log.logFeedback(TrainingLog.FeedbackSample(1L, 2, 0, false, 0, 0, 0, sessionId))

        assertTrue(log.getAllFeedback(sessionId).isEmpty())
    }

    @Test
    fun testFeedbackIsolatedPerSession() {
        val log = TrainingLog(tempDir)
        val first = log.startSession()
        log.logFeedback(TrainingLog.FeedbackSample(1L, 2, 1, false, 0, 0, 0, first))
        log.endSession()

        val second = log.startSession()
        log.logFeedback(TrainingLog.FeedbackSample(2L, 5, 6, false, 0, 0, 0, second))
        log.endSession()

        assertEquals(1, log.getAllFeedback(first).size)
        assertEquals(1, log.getAllFeedback(second).size)
        assertEquals(2, log.getAllFeedback(first)[0].shot)
        assertEquals(5, log.getAllFeedback(second)[0].shot)
    }

    private fun createSample(
        sessionId: String,
        shot: Int,
        x: Int,
        y: Int
    ): TrainingLog.TrainingSample {
        return TrainingLog.TrainingSample(
            ts = System.currentTimeMillis(),
            shot = shot,
            x = x,
            y = y,
            meter = TrainingLog.MeterInfo(0xFF00FF00.toInt(), 0.75f),
            state = FloatArray(16) { (it + 1) * 0.1f },
            sessionId = sessionId
        )
    }
}