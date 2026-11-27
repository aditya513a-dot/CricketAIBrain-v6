package com.cricketai.brain.brain

import android.content.Context
import com.cricketai.brain.core.LogBuffer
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
class TrainingLog(private val baseDir: File) {

    /** Production constructor that derives baseDir from Context.filesDir. */
    constructor(context: Context) : this(context.filesDir)

    private val TAG = "TrainingLog"

    @Volatile
    private var currentWriter: BufferedWriter? = null
    @Volatile
    private var currentSessionIdInternal: String? = null
    @Volatile
    private var currentFile: File? = null
    @Volatile
    private var feedbackWriter: BufferedWriter? = null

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
     * One manual outcome label from the REC reward pad (Step 8d).
     * Stored in a separate JSONL file so the sample stream keeps its shape.
     */
    data class FeedbackSample(
        val ts: Long,
        val shot: Int,
        val runs: Int,
        val wicket: Boolean,
        val timingErrorMs: Int,
        val x: Int,
        val y: Int,
        val sessionId: String
    )

    /**
     * Starts a new REC session. Returns a unique session ID.
     * Creates a new JSONL file under baseDir/training/training_log_<sessionId>.jsonl
     */
    fun startSession(): String {
        closeCurrentFile()
        val sessionId = "rec_${System.currentTimeMillis()}_${UUID.randomUUID().toString().substring(0, 8)}"
        val dir = File(baseDir, "training")
        if (!dir.exists() && !dir.mkdirs()) {
            LogBuffer.e(TAG, "Failed to create training directory")
        }
        val file = File(dir, "training_log_$sessionId.jsonl")
        try {
            currentWriter = BufferedWriter(FileWriter(file, false))
            currentSessionIdInternal = sessionId
            currentFile = file
            // Feedback has its own file so parsers of the sample stream stay simple.
            try {
                val feedback = File(dir, "training_feedback_$sessionId.jsonl")
                feedbackWriter = BufferedWriter(FileWriter(feedback, false))
            } catch (e: Exception) {
                feedbackWriter = null
                LogBuffer.w(TAG, "Could not open feedback log for $sessionId")
            }
            LogBuffer.i(TAG, "Started training session $sessionId -> ${file.name}")
        } catch (e: Exception) {
            LogBuffer.e(TAG, "Failed to open training log file", e)
            currentSessionIdInternal = null
        }
        return sessionId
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
                // JSONObject rejects NaN/Infinity, so sanitize before writing.
                meterObj.put("position", if (sample.meter.position.isFinite()) sample.meter.position else 0f)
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

    /**
     * Appends one manual reward label (runs/wicket) for the current session.
     * Invalid shots or runs outside 0..6 are dropped, never clamped into fake
     * data. Runs on the UI thread, so the writer is guarded by its own lock.
     */
    fun logFeedback(feedback: FeedbackSample) {
        val writer = feedbackWriter ?: return
        val sessionId = currentSessionIdInternal ?: return
        if (feedback.sessionId != sessionId) {
            LogBuffer.w(TAG, "Feedback sessionId mismatch, dropping")
            return
        }
        if (feedback.shot !in 2..9) {
            LogBuffer.w(TAG, "Feedback for invalid shot ${feedback.shot} dropped")
            return
        }
        if (feedback.runs !in 0..MAX_FEEDBACK_RUNS) {
            LogBuffer.w(TAG, "Feedback runs ${feedback.runs} out of range, dropped")
            return
        }
        synchronized(writer) {
            try {
                val json = JSONObject()
                json.put("ts", feedback.ts)
                json.put("shot", feedback.shot)
                json.put("runs", feedback.runs)
                json.put("wicket", feedback.wicket)
                json.put("timingErrorMs", feedback.timingErrorMs)
                json.put("x", feedback.x)
                json.put("y", feedback.y)
                json.put("sessionId", sessionId)
                writer.write(json.toString())
                writer.newLine()
                writer.flush()
            } catch (e: Exception) {
                LogBuffer.e(TAG, "Failed to write feedback sample", e)
            }
        }
    }

    /** Reads the manual reward labels of one session (empty when none exist). */
    fun getAllFeedback(sessionId: String): List<FeedbackSample> {
        val file = File(File(baseDir, "training"), "training_feedback_$sessionId.jsonl")
        if (!file.isFile) return emptyList()
        val out = mutableListOf<FeedbackSample>()
        var reader: BufferedReader? = null
        try {
            reader = BufferedReader(FileReader(file))
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                try {
                    val json = JSONObject(line)
                    out.add(
                        FeedbackSample(
                            ts = json.getLong("ts"),
                            shot = json.getInt("shot"),
                            runs = json.getInt("runs"),
                            wicket = json.getBoolean("wicket"),
                            timingErrorMs = json.getInt("timingErrorMs"),
                            x = json.getInt("x"),
                            y = json.getInt("y"),
                            sessionId = json.getString("sessionId")
                        )
                    )
                } catch (e: Exception) {
                    LogBuffer.w(TAG, "Skipping malformed feedback line in ${file.name}: ${e.message}")
                }
            }
        } catch (e: Exception) {
            LogBuffer.e(TAG, "Failed to read feedback log ${file.name}", e)
        } finally {
            reader?.close()
        }
        return out
    }

    /** Ends the current session and closes the file. */
    fun endSession() {
        closeCurrentFile()
    }

    /** Reads all samples from a given session file (for imitation bootstrap). */
    fun getAllSamples(sessionId: String): List<TrainingSample> {
        val dir = File(baseDir, "training")
        val file = File(dir, "training_log_$sessionId.jsonl")
        return if (file.isFile) {
            parseFile(file)
        } else {
            emptyList()
        }
    }

    /** Reads all samples from all session files (for full bootstrap). */
    fun getAllSamplesAllSessions(): List<TrainingSample> {
        val dir = File(baseDir, "training")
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

        val feedback = feedbackWriter
        feedbackWriter = null
        try {
            feedback?.close()
        } catch (e: Exception) {
            LogBuffer.w(TAG, "Failed to close feedback log: ${e.message}")
        }
    }

    /** Returns the current session ID, or null if no session is active. */
    val currentSessionId: String?
        get() = currentSessionIdInternal

    companion object {
        /** Highest outcome accepted from the manual reward pad (a six). */
        const val MAX_FEEDBACK_RUNS = 6

        /** Key for prefs to remember last session (optional). */
        const val PREFS_LAST_SESSION = "last_training_session"
    }
}