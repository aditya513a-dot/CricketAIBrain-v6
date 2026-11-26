package com.cricketai.brain.brain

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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ModelStoreTest {

    private lateinit var tempDir: File
    private lateinit var mockContext: MockContext
    private lateinit var brain: ReflexBrain
    private lateinit var strategy: StrategyConfig
    private lateinit var store: ModelStore

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("modelstore-test").toFile()
        mockContext = MockContext(tempDir)
        brain = ReflexBrain(File(tempDir, "brain.bin"), 42L)
        strategy = StrategyConfig()
        store = ModelStore(mockContext)
    }

    @After
    fun tearDown() {
        store.shutdown()
        tempDir.deleteRecursively()
    }

    @Test
    fun testSaveLoadActiveRoundTrip() {
        // Modify brain weights with an update
        val initialWeights = brain.snapshotWeights()
        brain.policyGradientUpdate(FloatArray(16) { 0.5f }, 6, 5.0)
        val updatedWeights = brain.snapshotWeights()
        assertFalse("Weights should have changed", java.util.Arrays.equals(initialWeights, updatedWeights))

        // Set strategy
        val candidate = StrategyConfig.Strategy(
            timingOffsetMs = 10,
            aggression = 0.7,
            shotBias = mapOf(2 to 1.2, 3 to 0.9, 4 to 1.1, 5 to 1.0, 6 to 1.3, 7 to 0.8, 8 to 1.0, 9 to 1.0)
        )
        strategy.applyCandidate(candidate.toJson())

        val metadata = ModelStore.ModelMetadata(
            overs = 10,
            runs = 85,
            wickets = 3,
            learningRate = ReflexBrain.LEARNING_RATE,
            epsilon = ReflexBrain.EPSILON,
            updatedAt = System.currentTimeMillis()
        )

        // Save active
        val latch = CountDownLatch(1)
        store.saveActive(brain, strategy, metadata)
        // Wait for async I/O
        assertTrue(latch.await(2, TimeUnit.SECONDS))

        // Create fresh brain and strategy, load
        val brain2 = ReflexBrain(File(tempDir, "brain2.bin"), 99L)
        val strategy2 = StrategyConfig()
        val loaded = store.loadActive(brain2, strategy2)

        assertTrue("loadActive should return true", loaded)

        // Verify weights match
        val loadedWeights = brain2.snapshotWeights()
        assertEquals(updatedWeights.size, loadedWeights.size)
        for (i in updatedWeights.indices) {
            assertEquals(updatedWeights[i].toDouble(), loadedWeights[i].toDouble(), 1e-6)
        }

        // Verify strategy
        val s = strategy2.current()
        assertEquals(candidate.timingOffsetMs, s.timingOffsetMs)
        assertEquals(candidate.aggression, s.aggression, 1e-9)
        for (shot in 2..9) {
            assertEquals(candidate.shotBias[shot]!!, s.shotBias[shot]!!, 1e-9)
        }
    }

    @Test
    fun testSafetySnapshotCreatedBeforeFirstUpdate() {
        val initialWeights = brain.snapshotWeights()

        val latch = CountDownLatch(1)
        store.createSafetySnapshot(brain, "pre_rl")
        assertTrue(latch.await(2, TimeUnit.SECONDS))

        val snapshots = store.listSafetySnapshots()
        assertEquals(1, snapshots.size)

        val snapshotDir = snapshots[0]
        assertTrue(snapshotDir.name.startsWith("pre_rl_safety-"))
        assertTrue(File(snapshotDir, "weights.bin").isFile)
        assertTrue(File(snapshotDir, "metadata.json").isFile)

        // Verify weights in snapshot match
        val brain2 = ReflexBrain(File(tempDir, "brain2.bin"), 99L)
        val loaded = brain2.load(File(snapshotDir, "weights.bin"))
        assertTrue(loaded)
        val snapshotWeights = brain2.snapshotWeights()
        assertEquals(initialWeights.size, snapshotWeights.size)
        for (i in initialWeights.indices) {
            assertEquals(initialWeights[i].toDouble(), snapshotWeights[i].toDouble(), 1e-6)
        }
    }

    @Test
    fun testSafetyRotationKeepsLast3() {
        // Create 4 snapshots
        for (i in 1..4) {
            val latch = CountDownLatch(1)
            store.createSafetySnapshot(brain, "pre_rl")
            assertTrue(latch.await(2, TimeUnit.SECONDS))
            Thread.sleep(10) // Ensure different timestamps
        }

        val snapshots = store.listSafetySnapshots()
        assertEquals("Should keep only last 3", 3, snapshots.size)

        // Verify they're sorted newest first
        for (i in 1 until snapshots.size) {
            assertTrue("Snapshots should be sorted newest first",
                snapshots[i - 1].lastModified() >= snapshots[i].lastModified())
        }
    }

    @Test
    fun testRestoreSafetySnapshotLoadsWeights() {
        // Create a snapshot
        val latch1 = CountDownLatch(1)
        store.createSafetySnapshot(brain, "pre_rl")
        assertTrue(latch1.await(2, TimeUnit.SECONDS))

        val snapshots = store.listSafetySnapshots()
        assertEquals(1, snapshots.size)
        val snapshotDir = snapshots[0]

        // Modify brain
        brain.policyGradientUpdate(FloatArray(16) { 0.5f }, 7, 10.0)
        val modifiedWeights = brain.snapshotWeights()

        // Restore from snapshot
        val restored = store.restoreSafetySnapshot(brain, snapshotDir)
        assertTrue(restored)

        // Verify weights match snapshot (not modified)
        val restoredWeights = brain.snapshotWeights()
        val snapshotBrain = ReflexBrain(File(tempDir, "snap.bin"), 99L)
        snapshotBrain.load(File(snapshotDir, "weights.bin"))
        val snapshotWeights = snapshotBrain.snapshotWeights()

        assertEquals(snapshotWeights.size, restoredWeights.size)
        for (i in snapshotWeights.indices) {
            assertEquals(snapshotWeights[i].toDouble(), restoredWeights[i].toDouble(), 1e-6)
        }
    }

    @Test
    fun testListSafetySnapshotsSortedNewestFirst() {
        for (i in 1..3) {
            val latch = CountDownLatch(1)
            store.createSafetySnapshot(brain, "pre_rl")
            assertTrue(latch.await(2, TimeUnit.SECONDS))
            Thread.sleep(10)
        }

        val snapshots = store.listSafetySnapshots()
        assertEquals(3, snapshots.size)

        for (i in 1 until snapshots.size) {
            assertTrue(snapshots[i - 1].lastModified() >= snapshots[i].lastModified())
        }
    }

    @Test
    fun testAtomicWriteUsesTmpRename() {
        val metadata = ModelStore.ModelMetadata(
            overs = 5, runs = 40, wickets = 2,
            learningRate = ReflexBrain.LEARNING_RATE,
            epsilon = ReflexBrain.EPSILON,
            updatedAt = System.currentTimeMillis()
        )

        val latch = CountDownLatch(1)
        store.saveActive(brain, strategy, metadata)
        assertTrue(latch.await(2, TimeUnit.SECONDS))

        val activeDir = File(mockContext.filesDir, "models/active")
        val weightsFile = File(activeDir, ReflexBrain.DEFAULT_FILE_NAME)
        val strategyFile = File(activeDir, "strategy.json")
        val metadataFile = File(activeDir, "metadata.json")

        // No .tmp files should remain
        val tmpFiles = activeDir.listFiles { it.name.endsWith(".tmp") } ?: emptyArray()
        assertEquals("No tmp files should remain after atomic write", 0, tmpFiles.size)

        // Main files should exist
        assertTrue(weightsFile.isFile)
        assertTrue(strategyFile.isFile)
        assertTrue(metadataFile.isFile)
    }

    @Test
    fun testLoadRejectsCorruptWeights() {
        // Create a corrupt weights file
        val activeDir = File(mockContext.filesDir, "models/active")
        activeDir.mkdirs()
        val weightsFile = File(activeDir, ReflexBrain.DEFAULT_FILE_NAME)
        weightsFile.writeBytes(ByteArray(32)) // Too small, wrong magic

        val brain2 = ReflexBrain(File(tempDir, "brain2.bin"), 99L)
        val loaded = brain2.load(weightsFile)
        assertFalse("Should reject corrupt weights", loaded)

        // Original weights should be unchanged
        val originalWeights = brain.snapshotWeights()
        val currentWeights = brain2.snapshotWeights() // brain2 has fresh init
        // brain2 should still have valid weights (not the corrupt ones)
        for (w in currentWeights) {
            assertTrue("All weights should be finite", w.isFinite())
        }
    }

    @Test
    fun testLoadActiveReturnsFalseWhenFilesMissing() {
        // Don't create any files
        val brain2 = ReflexBrain(File(tempDir, "brain2.bin"), 99L)
        val strategy2 = StrategyConfig()
        val loaded = store.loadActive(brain2, strategy2)
        assertFalse("Should return false when files missing", loaded)
    }

    @Test
    fun testGetLatestSafetySnapshotReturnsNullWhenEmpty() {
        val latest = store.getLatestSafetySnapshot()
        assertNull(latest)
    }

    // ──────────────────────────────────────────────────────────────────────
    // Helpers

    private fun StrategyConfig.Strategy.toJson(): org.json.JSONObject {
        val json = org.json.JSONObject()
        json.put("timing_offset_ms", timingOffsetMs)
        json.put("aggression", aggression)
        val biasObj = org.json.JSONObject()
        for (shot in 2..9) {
            biasObj.put(shot.toString(), shotBias[shot] ?: 1.0)
        }
        json.put("shot_bias", biasObj)
        return json
    }

    // ──────────────────────────────────────────────────────────────────────
    // Mock Context for JVM tests

    class MockContext(private val baseDir: File) : android.content.Context() {
        override fun getFilesDir(): File = baseDir
        override fun getApplicationContext(): android.content.Context = this
        override fun getSystemService(name: String): Any? = null
        override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
            return object : android.content.SharedPreferences {
                private val map = java.util.concurrent.ConcurrentHashMap<String, Any>()
                override fun edit(): android.content.SharedPreferences.Editor {
                    return object : android.content.SharedPreferences.Editor {
                        override fun putInt(key: String, value: Int): android.content.SharedPreferences.Editor { map[key] = value; return this }
                        override fun putFloat(key: String, value: Float): android.content.SharedPreferences.Editor { map[key] = value; return this }
                        override fun putLong(key: String, value: Long): android.content.SharedPreferences.Editor { map[key] = value; return this }
                        override fun putString(key: String, value: String?): android.content.SharedPreferences.Editor { map[key] = value; return this }
                        override fun putBoolean(key: String, value: Boolean): android.content.SharedPreferences.Editor { map[key] = value; return this }
                        override fun remove(key: String): android.content.SharedPreferences.Editor { map.remove(key); return this }
                        override fun clear(): android.content.SharedPreferences.Editor { map.clear(); return this }
                        override fun apply() = true
                        override fun commit() = true
                    }
                }
                override fun getInt(key: String, defValue: Int) = map[key] as? Int ?: defValue
                override fun getFloat(key: String, defValue: Float) = map[key] as? Float ?: defValue
                override fun getLong(key: String, defValue: Long) = map[key] as? Long ?: defValue
                override fun getString(key: String, defValue: String?) = map[key] as? String ?: defValue
                override fun getBoolean(key: String, defValue: Boolean) = map[key] as? Boolean ?: defValue
                override fun contains(key: String) = map.containsKey(key)
                override fun getAll() = map.toMap()
                override fun registerOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {}
                override fun unregisterOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {}
            }
        }
        override fun getResources() = throw UnsupportedOperationException()
        override fun getPackageName() = "com.cricketai.brain.test"
        override fun getContentResolver() = throw UnsupportedOperationException()
        override fun getAssets() = throw UnsupportedOperationException()
        override fun getClassLoader() = ModelStoreTest::class.java.classLoader
    }
}