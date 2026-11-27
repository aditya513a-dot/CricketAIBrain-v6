package com.cricketai.brain.agent

import com.cricketai.brain.core.LogBuffer
import com.cricketai.brain.core.Prefs
import java.util.ArrayDeque

private const val TAG = "GameState"
private const val MAX_LAST_SIX = 6

/** One completed ball, as seen by the reward layer. */
data class BallOutcome(
    val shot: Int,
    val runs: Int,
    val wicket: Boolean,
    val timingErrorMs: Int
)

/** Emitted once when the sixth legal ball of an over is recorded. */
data class OverCompleted(
    val score: Int,
    val wickets: Int,
    val overs: Float,
    val lastSix: List<BallOutcome>
)

/**
 * Match bookkeeping for the agent and the coach: score, wickets, balls bowled
 * and the last six balls.
 *
 * Pure Kotlin; persistence goes through [Prefs] so JVM tests can use
 * `Prefs.fromBaseDir`. Every mutating method is synchronized because the agent
 * thread and the UI thread may both read a snapshot.
 */
class GameState(private val prefs: Prefs? = null) {

    data class Snapshot(
        val score: Int,
        val wickets: Int,
        val balls: Int,
        val lastSix: List<BallOutcome>,
        val ballsSinceWicket: Int
    ) {
        val overs: Float
            get() = balls / GameState.BALLS_PER_OVER.toFloat()

        val runRate: Float
            get() = if (overs > 0f) score / overs else 0f
    }

    private val recent = ArrayDeque<BallOutcome>(MAX_LAST_SIX)

    private var score = 0
    private var wickets = 0
    private var balls = 0
    private var ballsSinceWicket = 0

    /** Monotonic ball id guard: a repeated id can never score twice. */
    private var lastBallId = -1L

    init {
        loadPersisted()
    }

    /**
     * Records one confirmed ball.
     *
     * @param ballId monotonic id from the reward layer; ids <= the last accepted
     *   id are treated as duplicates and ignored.
     * @return the over summary when this ball completed an over, else null.
     */
    @Synchronized
    fun recordBall(outcome: BallOutcome, ballId: Long): OverCompleted? {
        if (ballId <= lastBallId) {
            LogBuffer.w(TAG, "duplicate ball ignored (id=$ballId, last=$lastBallId)")
            return null
        }
        lastBallId = ballId

        val safeRuns = outcome.runs.coerceAtLeast(0)
        score += safeRuns
        balls++

        if (outcome.wicket) {
            wickets++
            ballsSinceWicket = 0
        } else {
            ballsSinceWicket++
        }

        recent.addLast(outcome.copy(runs = safeRuns))
        while (recent.size > MAX_LAST_SIX) {
            recent.removeFirst()
        }
        persist()

        return if (balls % BALLS_PER_OVER == 0) {
            OverCompleted(
                score = score,
                wickets = wickets,
                overs = balls / BALLS_PER_OVER.toFloat(),
                lastSix = recent.toList()
            )
        } else {
            null
        }
    }

    /** Keeps the running score in sync with the confirmed OCR reading. */
    @Synchronized
    fun applyConfirmedScore(total: Int) {
        if (total < 0) return
        score = total
        persist()
    }

    @Synchronized
    fun snapshot(): Snapshot =
        Snapshot(score, wickets, balls, recent.toList(), ballsSinceWicket)

    @Synchronized
    fun reset() {
        score = 0
        wickets = 0
        balls = 0
        ballsSinceWicket = 0
        recent.clear()
        lastBallId = -1L
        persist()
    }

    private fun loadPersisted() {
        val store = prefs ?: return
        score = store.getInt(Prefs.KEY_RUNS, 0).coerceAtLeast(0)
        wickets = store.getInt(Prefs.KEY_WICKETS, 0).coerceAtLeast(0)
        // Only whole overs are persisted, so a mid-over restart resumes at the
        // start of the over. Exact ball count is tracked again from there.
        balls = store.getInt(Prefs.KEY_OVERS, 0).coerceAtLeast(0) * BALLS_PER_OVER
    }

    private fun persist() {
        val store = prefs ?: return
        store.putInt(Prefs.KEY_RUNS, score)
        store.putInt(Prefs.KEY_WICKETS, wickets)
        store.putInt(Prefs.KEY_OVERS, balls / BALLS_PER_OVER)
    }

    companion object {
        /** Legal balls in one over; shared by status text and reward bookkeeping. */
        const val BALLS_PER_OVER = 6
    }
}
