package com.cricketai.brain.core

import android.content.Context
import android.content.Intent
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Small in-memory log ring buffer (max [MAX_LINES] lines) so the owner can share
 * a short trace from the app without any file provider.
 *
 * Never log API keys or other secrets here.
 */
object LogBuffer {

    const val MAX_LINES = 400

    private const val SHARE_SUBJECT = "CricketAI Brain log"
    private const val SHARE_TITLE = "Share CricketAI log"

    private val lines = ArrayDeque<String>(MAX_LINES)
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private var dropped = 0L

    @Synchronized
    fun d(tag: String, message: String) = append("D", tag, message)

    @Synchronized
    fun i(tag: String, message: String) = append("I", tag, message)

    @Synchronized
    fun w(tag: String, message: String) = append("W", tag, message)

    @Synchronized
    fun e(tag: String, message: String, error: Throwable? = null) {
        val suffix = if (error == null) "" else ": ${error.javaClass.simpleName} ${error.message ?: ""}"
        append("E", tag, message + suffix)
    }

    @Synchronized
    fun snapshot(): List<String> = lines.toList()

    @Synchronized
    fun dump(): String = lines.joinToString(separator = "\n")

    @Synchronized
    fun clear() {
        lines.clear()
        dropped = 0L
    }

    /** Number of lines that were evicted because the buffer was full. */
    @Synchronized
    fun droppedCount(): Long = dropped

    /** Opens the system share sheet with the current buffer as plain text. */
    fun share(context: Context) {
        val text = dump().ifEmpty { "No log lines yet." }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, SHARE_SUBJECT)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(send, SHARE_TITLE).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun append(level: String, tag: String, message: String) {
        if (lines.size >= MAX_LINES) {
            lines.removeFirst()
            dropped++
        }
        lines.addLast("${timeFormat.format(Date())} $level/$tag: $message")
    }
}
