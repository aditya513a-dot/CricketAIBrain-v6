package com.cricketai.brain.agent

import java.util.concurrent.atomic.AtomicLong

/** One touch point in screen pixels. Pure data so JVM tests need no Android. */
data class GesturePoint(val x: Float, val y: Float)

/** One stroke of a gesture: path points plus its time window inside the plan. */
data class GestureStroke(
    val points: List<GesturePoint>,
    val startTimeMs: Long = 0L,
    val durationMs: Long
)

/** A full gesture, possibly several strokes dispatched together. */
data class GesturePlan(val strokes: List<GestureStroke>, val label: String? = null)

/**
 * Hard Rule R5: every dispatched sequence carries a monotonic token. A mode
 * change, pause or service destroy bumps the token, which silently invalidates
 * callbacks from every older sequence.
 *
 * Deliberately free of Android imports so the token logic runs in JVM tests.
 */
class GestureSequencer {

    private val token = AtomicLong(0L)

    /** Starts a new sequence and invalidates every token handed out before it. */
    fun beginSequence(): Long = token.incrementAndGet()

    /**
     * Cancels all known sequences. The returned token is the new baseline and is
     * not active until the next [beginSequence].
     */
    fun cancelAll(): Long = token.incrementAndGet()

    fun currentToken(): Long = token.get()

    fun isActive(candidate: Long): Boolean = candidate == token.get()

    /** Runs [block] only while [candidate] is still the active sequence. */
    fun runIfActive(candidate: Long, block: () -> Unit): Boolean {
        if (!isActive(candidate)) return false
        block()
        return true
    }
}
