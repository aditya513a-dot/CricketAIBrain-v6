package com.cricketai.brain.brain

import android.content.Context
import com.cricketai.brain.core.LogBuffer
import com.cricketai.brain.core.Prefs
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.FileInputStream
import java.io.FileWriter
import java.io.FileReader
import java.io.BufferedReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService

/**
 * ModelStore: manages ReflexBrain weights, StrategyConfig, and safety snapshots.
 * Directory layout (AGENTS.md §8):
 *   filesDir/models/
 *     ├─ active/
 *     │   ├─ weights.bin          (ReflexBrain.DEFAULT_FILE_NAME)
 *     │   ├─ strategy.json
 *     │   └─ metadata.json
 *     ├─ named/                   (user-named manual saves, optional)
 *     └─ pre_rl_safety-<ts>/      (auto safety snapshots, keep last 3)
 *           ├─ weights.bin
 *           └─ metadata.json
 *
 * All I/O runs on a single-threaded IOExecutor to avoid blocking the agent thread.
 * Pure JVM I/O (java.io.File) — unit-testable without Android framework.
 */
class ModelStore(private val context: Context) {

    constructor(baseDir: File) : this(TestContext(baseDir))

    private val prefs = Prefs(context)
    private val TAG = "ModelStore"

    /** Test-only Context implementation that provides filesDir without Android framework. */
    private class TestContext(private val baseDir: File) : android.content.Context() {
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
        override fun getClassLoader() = ModelStore::class.java.classLoader
    }

    private val ioExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private val modelsDir = File(context.filesDir, "models")
    private val activeDir = File(modelsDir, "active")
    private val safetyBaseDir = modelsDir
    private val namedDir = File(modelsDir, "named")

    init {
        activeDir.mkdirs()
        namedDir.mkdirs()
    }

    data class ModelMetadata(
        val overs: Int,
        val runs: Int,
        val wickets: Int,
        val learningRate: Float,
        val epsilon: Float,
        val updatedAt: Long   // epoch millis
    ) {
        fun toJson(): JSONObject {
            return JSONObject().apply {
                put("overs", overs)
                put("runs", runs)
                put("wickets", wickets)
                put("learningRate", learningRate)
                put("epsilon", epsilon)
                put("updatedAt", updatedAt)
            }
        }

        companion object {
            fun fromJson(json: JSONObject): ModelMetadata {
                return ModelMetadata(
                    overs = json.getInt("overs"),
                    runs = json.getInt("runs"),
                    wickets = json.getInt("wickets"),
                    learningRate = json.getDouble("learningRate").toFloat(),
                    epsilon = json.getDouble("epsilon").toFloat(),
                    updatedAt = json.getLong("updatedAt")
                )
            }
        }
    }

    // ──────────────────────────────────────────────────────────────────────
    // Active model (weights + strategy + metadata)

    /** Saves the current brain weights, strategy, and metadata atomically (tmp + rename). */
    fun saveActive(
        brain: ReflexBrain,
        strategy: StrategyConfig,
        metadata: ModelMetadata
    ) {
        ioExecutor.execute {
            try {
                if (!activeDir.exists() && !activeDir.mkdirs()) {
                    LogBuffer.e(TAG, "Cannot create active dir")
                    return@execute
                }

                // 1) weights.bin (atomic tmp + rename)
                val weightsFile = File(activeDir, ReflexBrain.DEFAULT_FILE_NAME)
                val tmpWeights = File(activeDir, weightsFile.name + ".tmp")
                val saved = brain.save(tmpWeights)
                if (!saved) {
                    LogBuffer.e(TAG, "Failed to save weights to tmp")
                    return@execute
                }
                if (weightsFile.exists() && !weightsFile.delete()) {
                    LogBuffer.w(TAG, "Could not delete old weights.bin")
                }
                if (!tmpWeights.renameTo(weightsFile)) {
                    LogBuffer.e(TAG, "Failed to rename weights tmp")
                    tmpWeights.delete()
                    return@execute
                }

                // 2) strategy.json
                val strategyFile = File(activeDir, "strategy.json")
                val tmpStrategy = File(activeDir, "strategy.json.tmp")
                FileWriter(tmpStrategy).use { out ->
                    out.write(strategy.toJson().toString(2))
                    out.flush()
                }
                if (strategyFile.exists() && !strategyFile.delete()) {
                    LogBuffer.w(TAG, "Could not delete old strategy.json")
                }
                if (!tmpStrategy.renameTo(strategyFile)) {
                    LogBuffer.e(TAG, "Failed to rename strategy tmp")
                    tmpStrategy.delete()
                    return@execute
                }

                // 3) metadata.json
                val metadataFile = File(activeDir, "metadata.json")
                val tmpMetadata = File(activeDir, "metadata.json.tmp")
                FileWriter(tmpMetadata).use { out ->
                    out.write(metadata.toJson().toString(2))
                    out.flush()
                }
                if (metadataFile.exists() && !metadataFile.delete()) {
                    LogBuffer.w(TAG, "Could not delete old metadata.json")
                }
                if (!tmpMetadata.renameTo(metadataFile)) {
                    LogBuffer.e(TAG, "Failed to rename metadata tmp")
                    tmpMetadata.delete()
                    return@execute
                }

                LogBuffer.i(TAG, "Saved active model (weights, strategy, metadata)")
            } catch (e: Exception) {
                LogBuffer.e(TAG, "saveActive failed", e)
            }
        }
    }

    /**
     * Loads active model into the given brain and strategy.
     * Returns true if all three files existed and loaded successfully.
     */
    fun loadActive(brain: ReflexBrain, strategy: StrategyConfig): Boolean {
        val weightsFile = File(activeDir, ReflexBrain.DEFAULT_FILE_NAME)
        val strategyFile = File(activeDir, "strategy.json")
        val metadataFile = File(activeDir, "metadata.json")

        if (!weightsFile.isFile || !strategyFile.isFile || !metadataFile.isFile) {
            LogBuffer.i(TAG, "Active model files not all present, skipping load")
            return false
        }

        val weightsLoaded = brain.load(weightsFile)
        if (!weightsLoaded) {
            LogBuffer.w(TAG, "Failed to load weights from active")
            return false
        }

        var strategyLoaded = false
        var metadata: ModelMetadata? = null
        try {
            val strategyJson = FileReader(strategyFile).use { it.readText() }
            strategy.loadFromJson(JSONObject(strategyJson))
            strategyLoaded = true

            val metadataJson = FileReader(metadataFile).use { it.readText() }
            metadata = ModelMetadata.fromJson(JSONObject(metadataJson))
        } catch (e: Exception) {
            LogBuffer.e(TAG, "Failed to load strategy or metadata", e)
            return false
        }

        if (strategyLoaded && metadata != null) {
            LogBuffer.i(TAG, "Loaded active model (weights, strategy, metadata)")
            return true
        }
        return false
    }

    // ──────────────────────────────────────────────────────────────────────
    // Safety snapshots (pre_rl_safety-<ts>)

    /**
     * Creates a safety snapshot before the first RL update of a PLAY session.
     * Called by AgentLoop when PLAY starts and before the first policyGradientUpdate.
     * After creation, rotates to keep only the 3 most recent snapshots.
     */
    fun createSafetySnapshot(brain: ReflexBrain, tag: String = "pre_rl") {
        ioExecutor.execute {
            try {
                val timestamp = System.currentTimeMillis()
                val dirName = "${tag}_safety-$timestamp"
                val snapshotDir = File(safetyBaseDir, dirName)
                if (!snapshotDir.mkdirs()) {
                    LogBuffer.e(TAG, "Failed to create safety snapshot dir $dirName")
                    return@execute
                }

                val weightsFile = File(snapshotDir, "weights.bin")
                val saved = brain.save(weightsFile)
                if (!saved) {
                    LogBuffer.e(TAG, "Failed to save safety weights")
                    snapshotDir.deleteRecursively()
                    return@execute
                }

                val metadata = ModelMetadata(
                    overs = prefs.getInt(Prefs.KEY_OVERS, 0),
                    runs = prefs.getInt(Prefs.KEY_RUNS, 0),
                    wickets = prefs.getInt(Prefs.KEY_WICKETS, 0),
                    learningRate = ReflexBrain.LEARNING_RATE.toFloat(),
                    epsilon = ReflexBrain.EPSILON.toFloat(),
                    updatedAt = timestamp
                )
                val metadataFile = File(snapshotDir, "metadata.json")
                FileWriter(metadataFile).use { out ->
                    out.write(metadata.toJson().toString(2))
                    out.flush()
                }

                LogBuffer.i(TAG, "Created safety snapshot: $dirName")

                // Rotate: keep only last 3
                rotateSafetySnapshots()
            } catch (e: Exception) {
                LogBuffer.e(TAG, "createSafetySnapshot failed", e)
            }
        }
    }

    /** Returns the most recent safety snapshot directory, or null if none exist. */
    fun getLatestSafetySnapshot(): File? {
        return listSafetySnapshots().firstOrNull()
    }

    /** Restores a safety snapshot into the given brain (for "Undo last training"). */
    fun restoreSafetySnapshot(brain: ReflexBrain, snapshotDir: File): Boolean {
        val weightsFile = File(snapshotDir, "weights.bin")
        if (!weightsFile.isFile) {
            LogBuffer.w(TAG, "Safety snapshot weights not found: ${snapshotDir.name}")
            return false
        }
        val loaded = brain.load(weightsFile)
        if (loaded) {
            LogBuffer.i(TAG, "Restored safety snapshot: ${snapshotDir.name}")
        } else {
            LogBuffer.w(TAG, "Failed to restore safety snapshot: ${snapshotDir.name}")
        }
        return loaded
    }

    /** Lists all safety snapshot directories, sorted newest first. */
    fun listSafetySnapshots(): List<File> {
        if (!safetyBaseDir.isDirectory) return emptyList()
        val snapshots = safetyBaseDir.listFiles()?.filter { dir ->
            dir.isDirectory && dir.name.startsWith("pre_rl_safety-")
        }?.toList() ?: emptyList()
        return snapshots.sortedByDescending { it.lastModified() }
    }

    private fun rotateSafetySnapshots() {
        val snapshots = listSafetySnapshots()
        if (snapshots.size > 3) {
            val toDelete = snapshots.drop(3)
            for (dir in toDelete) {
                try {
                    dir.deleteRecursively()
                    LogBuffer.i(TAG, "Rotated out old safety snapshot: ${dir.name}")
                } catch (e: Exception) {
                    LogBuffer.e(TAG, "Failed to delete old safety snapshot ${dir.name}", e)
                }
            }
        }
    }

    // ──────────────────────────────────────────────────────────────────────
    // Shutdown

    fun shutdown() {
        ioExecutor.shutdown()
    }

    companion object {
        const val SAFETY_PREFIX = "pre_rl_safety-"
    }
}