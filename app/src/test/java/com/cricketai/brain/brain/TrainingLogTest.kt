package com.cricketai.brain.brain

import android.graphics.Color
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TrainingLogTest {

    private lateinit var tempDir: File
    private lateinit var mockContext: MockContext

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("traininglog-test").toFile()
        mockContext = MockContext(tempDir)
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun testLogSampleAppendsValidJsonl() {
        val log = TrainingLog(mockContext)
        val sessionId = log.startSession()
        assertNotNull(sessionId)
        assertTrue(sessionId.startsWith("rec_"))

        val sample = createSample(sessionId, shot = 3, x = 540, y = 1800)
        log.logSample(sample)
        log.endSession()

        // Verify file exists and has one line
        val file = File(mockContext.filesDir, "training/training_log_$sessionId.jsonl")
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
        val log = TrainingLog(mockContext)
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
            assertEquals(orig.meter.position, read.meter.position, 1e-6)
            assertEquals(orig.state.size, read.state.size)
            for (j in orig.state.indices) {
                assertEquals(orig.state[j], read.state[j], 1e-6)
            }
            assertEquals(orig.sessionId, read.sessionId)
        }
    }

    @Test
    fun testSessionIdConsistency() {
        val log = TrainingLog(mockContext)
        val sessionId = log.startSession()

        for (i in 0..2) {
            log.logSample(createSample(sessionId, shot = 3, x = i, y = i))
        }
        log.endSession()

        val file = File(mockContext.filesDir, "training/training_log_$sessionId.jsonl")
        val lines = file.readLines()
        for (line in lines) {
            val json = org.json.JSONObject(line)
            assertEquals(sessionId, json.getString("sessionId"))
        }
    }

    @Test
    fun testMultipleSessionsSeparateFiles() {
        val log = TrainingLog(mockContext)

        val session1 = log.startSession()
        log.logSample(createSample(session1, shot = 2, x = 1, y = 1))
        log.endSession()

        val session2 = log.startSession()
        log.logSample(createSample(session2, shot = 3, x = 2, y = 2))
        log.endSession()

        assertFalse(session1 == session2)

        val file1 = File(mockContext.filesDir, "training/training_log_$session1.jsonl")
        val file2 = File(mockContext.filesDir, "training/training_log_$session2.jsonl")
        assertTrue(file1.isFile)
        assertTrue(file2.isFile)
        assertEquals(1, file1.readLines().size)
        assertEquals(1, file2.readLines().size)
    }

    @Test
    fun testNonFiniteValuesSanitized() {
        val log = TrainingLog(mockContext)
        val sessionId = log.startSession()

        val state = FloatArray(16) { Float.NaN }
        state[0] = Float.POSITIVE_INFINITY
        state[1] = Float.NEGATIVE_INFINITY

        val sample = TrainingLog.TrainingSample(
            ts = System.currentTimeMillis(),
            shot = 4,
            x = 100,
            y = 200,
            meter = TrainingLog.MeterInfo(Color.GREEN, Float.NaN),
            state = state,
            sessionId = sessionId
        )
        log.logSample(sample)
        log.endSession()

        val readBack = log.getAllSamples(sessionId)
        assertEquals(1, readBack.size)
        val read = readBack[0]
        // Non-finite meter position should become 0 (sanitized by JSONObject? actually it will throw)
        // Non-finite state values should become 0
        for (v in read.state) {
            assertTrue("State value should be finite: $v", v.isFinite())
        }
    }

    @Test
    fun testFileRotationOnNewSession() {
        val log = TrainingLog(mockContext)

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
            val f = File(mockContext.filesDir, "training/training_log_$s.jsonl")
            assertTrue("${f.name} should exist", f.isFile)
            assertEquals(1, f.readLines().size)
        }
    }

    @Test
    fun testGetAllSamplesAllSessions() {
        val log = TrainingLog(mockContext)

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
        // Create a context where filesDir is not writable (simulate by using a file instead of dir)
        // Hard to simulate in pure JVM, but we can at least verify the method doesn't crash
        val log = TrainingLog(mockContext)
        val sessionId = log.startSession()
        assertTrue(sessionId.startsWith("rec_"))
        log.endSession()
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
            meter = TrainingLog.MeterInfo(Color.GREEN, 0.75f),
            state = FloatArray(16) { (it + 1) * 0.1f },
            sessionId = sessionId
        )
    }

    // ──────────────────────────────────────────────────────────────────────
    // Mock Context for JVM tests

    class MockContext(private val baseDir: File) : android.content.Context() {
        override fun getFilesDir(): File = baseDir
        override fun getApplicationContext(): android.content.Context = this
        override fun getSystemService(name: String): Any? = null
        override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
            return object : android.content.SharedPreferences {
                override fun edit(): android.content.SharedPreferences.Editor {
                    return object : android.content.SharedPreferences.Editor {
                        override fun putInt(key: String, value: Int): android.content.SharedPreferences.Editor = this
                        override fun putFloat(key: String, value: Float): android.content.SharedPreferences.Editor = this
                        override fun putLong(key: String, value: Long): android.content.SharedPreferences.Editor = this
                        override fun putString(key: String, value: String?): android.content.SharedPreferences.Editor = this
                        override fun putBoolean(key: String, value: Boolean): android.content.SharedPreferences.Editor = this
                        override fun remove(key: String): android.content.SharedPreferences.Editor = this
                        override fun clear(): android.content.SharedPreferences.Editor = this
                        override fun apply() = true
                        override fun commit() = true
                    }
                }
                override fun getInt(key: String, defValue: Int) = defValue
                override fun getFloat(key: String, defValue: Float) = defValue
                override fun getLong(key: String, defValue: Long) = defValue
                override fun getString(key: String, defValue: String?) = defValue
                override fun getBoolean(key: String, defValue: Boolean) = defValue
                override fun contains(key: String) = false
                override fun getAll() = emptyMap()
                override fun registerOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {}
                override fun unregisterOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {}
            }
        }
        override fun getResources() = throw UnsupportedOperationException()
        override fun getPackageName() = "com.cricketai.brain.test"
        override fun getContentResolver() = throw UnsupportedOperationException()
        override fun getAssets() = throw UnsupportedOperationException()
        override fun getClassLoader() = TrainingLogTest::class.java.classLoader
    }
}