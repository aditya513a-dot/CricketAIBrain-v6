package com.cricketai.brain.brain

import android.content.Context
import com.cricketai.brain.core.LogBuffer
import com.cricketai.brain.core.Prefs
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.io.FileReader
import java.io.BufferedReader
import java.util.UUID
import org.json.JSONObject
import org.json.JSONArray

/**
 * TrainingLog: appends JSONL samples during REC mode for imitation bootstrap.
 * Pure JVM I/O (java.io.File) — no Android framework dependencies in the hot path.
 */
class TrainingLog(private val context: Context) {

    constructor(baseDir: File) : this(TestContext(baseDir))

    private val prefs = Prefs(context)
    private val TAG = "TrainingLog"

    /** Test-only Context implementation that provides filesDir without Android framework. */
    private class TestContext(private val baseDir: File) : android.content.Context() {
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
        override fun getClassLoader() = TrainingLog::class.java.classLoader
    }

    @Volatile
    private var currentWriter: BufferedWriter? = null
    @Volatile
    private var currentSessionIdInternal: String? = null
    @Volatile
    private var currentFile: File? = null

    data class MeterInfo(
        val color: Int,      // ARGB packed int
        val position: Float  // 0.0 .. 1.0
    )

    data class TrainingSample(
        val ts: Long,
        val shot: Int,           // shot code 2..9
        val x: Int,
        val y: Int,
        val meter: MeterInfo,
        val state: FloatArray,   // 16 features from FeatureExtractor
        val sessionId: String
    )

    /**
     * Starts a new REC session. Returns a unique session ID.
     * Creates a new JSONL file under filesDir/training/training_log_<sessionId>.jsonl
     */
    fun startSession(): String {
        closeCurrentFile()
        val sessionId = "rec_${System.currentTimeMillis()}_${UUID.randomUUID().toString().substring(0, 8)}"
        val dir = File(context.filesDir, "training")
        if (!dir.exists() && !dir.mkdirs()) {
            LogBuffer.e(TAG, "Failed to create training directory")
        }
        val file = File(dir, "training_log_$sessionId.jsonl")
        try {
            currentWriter = BufferedWriter(FileWriter(file, false))
            currentSessionIdInternal = sessionId
            currentFile = file
            LogBuffer.i(TAG, "Started training session $sessionId -> ${file.name}")
        } catch (e: Exception) {
            LogBuffer.e(TAG, "Failed to open training log file", e)
currentSessionIdInternal = null
        }
        return sessionId ?: ""
    }

    /**
     * Appends one training sample as a JSONL line.
     * Thread-safe: called from main thread (touch handler) but uses synchronized writer.
     */
    fun logSample(sample: TrainingSample) {
        val writer = currentWriter ?: return
        val sessionId = currentSessionIdInternal ?: return
        if (sample.sessionId != sessionId) {
            LogBuffer.w(TAG, "Sample sessionId mismatch, dropping")
            return
        }
        synchronized(writer) {
            try {
                val json = JSONObject()
                json.put("ts", sample.ts)
                json.put("shot", sample.shot)
                json.put("x", sample.x)
                json.put("y", sample.y)
                val meterObj = JSONObject()
                meterObj.put("color", sample.meter.color)
                meterObj.put("position", sample.meter.position)
                json.put("meter", meterObj)
                val stateArray = JSONArray()
                for (v in sample.state) {
                    // Sanitize non-finite values
                    val fv = if (v.isFinite()) v else 0f
                    stateArray.put(fv)
                }
                json.put("state", stateArray)
                json.put("sessionId", sessionId)
                writer.write(json.toString())
                writer.newLine()
                writer.flush()
            } catch (e: Exception) {
                LogBuffer.e(TAG, "Failed to write training sample", e)
            }
        }
    }

    /** Ends the current session and closes the file. */
    fun endSession() {
        closeCurrentFile()
    }

    /** Reads all samples from a given session file (for imitation bootstrap). */
    fun getAllSamples(sessionId: String): List<TrainingSample> {
        val dir = File(context.filesDir, "training")
        val file = File(dir, "training_log_$sessionId.jsonl")
        return if (file.isFile) {
            parseFile(file)
        } else {
            emptyList()
        }
    }

    /** Reads all samples from all session files (for full bootstrap). */
    fun getAllSamplesAllSessions(): List<TrainingSample> {
        val dir = File(context.filesDir, "training")
        if (!dir.isDirectory) return emptyList()
        val allSamples = mutableListOf<TrainingSample>()
        for (file in dir.listFiles() ?: emptyArray()) {
            if (file.name.startsWith("training_log_") && file.name.endsWith(".jsonl")) {
                allSamples.addAll(parseFile(file))
            }
        }
        return allSamples
    }

    private fun parseFile(file: File): List<TrainingSample> {
        val samples = mutableListOf<TrainingSample>()
        var reader: BufferedReader? = null
        try {
            reader = BufferedReader(FileReader(file))
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                try {
                    val json = JSONObject(line)
                    val ts = json.getLong("ts")
                    val shot = json.getInt("shot")
                    val x = json.getInt("x")
                    val y = json.getInt("y")
                    val meterObj = json.getJSONObject("meter")
                    val color = meterObj.getInt("color")
                    val position = meterObj.getDouble("position").toFloat()
                    val stateArray = json.getJSONArray("state")
                    val state = FloatArray(stateArray.length())
                    for (i in 0 until stateArray.length()) {
                        state[i] = stateArray.getDouble(i).toFloat()
                    }
                    val sessionId = json.getString("sessionId")
                    val meter = MeterInfo(color, position)
                    samples.add(TrainingSample(ts, shot, x, y, meter, state, sessionId))
                } catch (e: Exception) {
                    LogBuffer.w(TAG, "Skipping malformed line in ${file.name}: ${e.message}")
                }
            }
        } catch (e: Exception) {
            LogBuffer.e(TAG, "Failed to read training log ${file.name}", e)
        } finally {
            reader?.close()
        }
        return samples
    }

    private fun closeCurrentFile() {
        val writer = currentWriter
        currentWriter = null
        currentSessionIdInternal = null
        currentFile = null
        writer?.close()
    }

    /** Returns the current session ID, or null if no session is active. */
    val currentSessionId: String?
        get() = currentSessionIdInternal

    companion object {
        /** Key for prefs to remember last session (optional). */
        const val PREFS_LAST_SESSION = "last_training_session"
    }
}