package com.cricketai.brain.brain

import android.content.Context
import com.cricketai.brain.core.LogBuffer
import com.cricketai.brain.core.Prefs
import org.json.JSONObject
import java.io.File
import java.io.FileWriter
import java.io.FileReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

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
class ModelStore(private val baseDir: File) {

    /** Production constructor that derives baseDir from Context.filesDir. */
    constructor(context: Context) : this(context.filesDir)

    private val prefs = Prefs.fromBaseDir(baseDir)
    private val TAG = "ModelStore"

    private val ioExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private val modelsDir = File(baseDir, "models")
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
     *
     * @param onComplete invoked on the IO thread with the snapshot directory, or
     *   null when the snapshot could not be created. AgentLoop uses it to gate
     *   RL updates: no snapshot, no weight change.
     */
    fun createSafetySnapshot(
        brain: ReflexBrain,
        tag: String = "pre_rl",
        onComplete: ((File?) -> Unit)? = null
    ) {
        try {
            ioExecutor.execute {
                var result: File? = null
                try {
                    val timestamp = System.currentTimeMillis()
                    val dirName = "${tag}_safety-$timestamp"
                    val snapshotDir = File(safetyBaseDir, dirName)
                    if (!snapshotDir.mkdirs()) {
                        LogBuffer.e(TAG, "Failed to create safety snapshot dir $dirName")
                        notifySnapshot(onComplete, null)
                        return@execute
                    }

                    val weightsFile = File(snapshotDir, "weights.bin")
                    val saved = brain.save(weightsFile)
                    if (!saved) {
                        LogBuffer.e(TAG, "Failed to save safety weights")
                        snapshotDir.deleteRecursively()
                        notifySnapshot(onComplete, null)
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
                    result = snapshotDir
                } catch (e: Exception) {
                    LogBuffer.e(TAG, "createSafetySnapshot failed", e)
                }
                notifySnapshot(onComplete, result)
            }
        } catch (e: RejectedExecutionException) {
            // Store already shut down (EXIT path): report failure, never throw.
            LogBuffer.w(TAG, "createSafetySnapshot after shutdown")
            notifySnapshot(onComplete, null)
        }
    }

    private fun notifySnapshot(onComplete: ((File?) -> Unit)?, dir: File?) {
        try {
            onComplete?.invoke(dir)
        } catch (t: Throwable) {
            LogBuffer.e(TAG, "safety snapshot callback failed", t)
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

    /**
     * Blocks until every queued I/O task has run, so callers can verify results
     * without racing the IO executor. Intended for tests and ordered shutdown.
     */
    fun awaitIdle(timeoutMs: Long = 2000L): Boolean {
        val latch = CountDownLatch(1)
        try {
            ioExecutor.execute { latch.countDown() }
        } catch (e: RejectedExecutionException) {
            LogBuffer.w(TAG, "awaitIdle after shutdown")
            return false
        }
        return try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }
}
