package com.cricketai.brain.agent

import com.cricketai.brain.brain.FeatureExtractor
import com.cricketai.brain.brain.ReflexBrain
import com.cricketai.brain.brain.StrategyConfig
import com.cricketai.brain.core.LogBuffer
import com.cricketai.brain.vision.CalibrationData
import java.util.ArrayDeque
import java.util.Random

/** Everything the pure agent core needs for one tick, gathered by the Android shell. */
data class AgentTickInput(
    val nowMs: Long,
    val playing: Boolean,
    val paused: Boolean,
    val frame: GameFrame?,
    val calibration: CalibrationData
)

/**
 * Work the Android shell must perform after a tick.
 *
 * The core never touches a Handler, a Service or a gesture API: it only says
 * what should happen, which keeps the whole decision path JVM-testable.
 */
data class AgentTickResult(
    /** Take a safety snapshot before any RL update of this PLAY session. */
    val requestSafetySnapshot: Boolean = false,
    /** Token to echo back through [AgentEngine.onSafetySnapshotReady]. */
    val safetySnapshotToken: Long = 0L,
    /** Invalidate every in-flight gesture sequence (pause / stop / mode change). */
    val cancelGestures: Boolean = false,
    val decision: ShotDecision? = null,
    val gesture: GesturePlan? = null,
    val learnedReward: BallReward? = null,
    val overCompleted: OverCompleted? = null
)

/**
 * Converts a meter position into a signed timing error. The ideal release point
 * and the 100 ms span are first-run tuning constants, isolated here so a real
 * device run only has to touch one place.
 */
object MeterTiming {

    const val IDEAL_POSITION = 0.5f
    const val MAX_ERROR_MS = 100

    fun errorMs(
        position: Float,
        ideal: Float = IDEAL_POSITION,
        maxErrorMs: Int = MAX_ERROR_MS
    ): Int {
        if (!position.isFinite()) return 0
        val offset = (position.coerceIn(0f, 1f) - ideal).coerceIn(-1f, 1f)
        return (offset * 2f * maxErrorMs).toInt().coerceIn(-maxErrorMs, maxErrorMs)
    }
}

/**
 * Pure orchestration core for one PLAY session.
 *
 * Responsibilities:
 *  - one DECIDE per ball through [AgentCycle] (R5-friendly, no duplicate taps),
 *  - frame -> features -> coach-biased shot -> two-stroke gesture plan,
 *  - confirmed reward -> policy-gradient update, but **only after** the safety
 *    snapshot callback succeeded; earlier updates are deferred, never dropped,
 *  - pause (R6) cancels gestures and stops deciding, while vision keeps running,
 *  - over detection through [GameState] for the coach in Step 9.
 *
 * All public methods are synchronized because the Android shell calls the
 * snapshot callback from the IO executor while ticks run on the agent thread.
 */
class AgentEngine(
    private val brain: ReflexBrain,
    private val gameState: GameState,
    private val strategy: StrategyConfig = StrategyConfig(),
    private val rewardDetector: RewardDetector = RewardDetector(),
    private val extractor: FeatureExtractor = FeatureExtractor(),
    private val cycle: AgentCycle = AgentCycle(),
    private val random: Random = Random(0L),
    private val snapshotRetryMs: Long = SNAPSHOT_RETRY_MS,
    private val maxDeferredUpdates: Int = MAX_DEFERRED_UPDATES
) {

    private class PendingShot(
        val state: FloatArray,
        val shot: Int,
        val timingErrorMs: Int
    )

    private class DeferredUpdate(
        val state: FloatArray,
        val shot: Int,
        val reward: Double
    )

    // The planner is built with a placeholder calibration; each decide() call
    // passes the live calibration so CAL can change without rebuilding the core.
    private val planner = ShotPlanner(brain, CalibrationData.DEFAULT, random, ReflexBrain.EPSILON)

    private val deferred = ArrayDeque<DeferredUpdate>()

    private var pending: PendingShot? = null
    private var wasPlaying = false
    private var safetyReady = false
    private var snapshotRequested = false
    private var snapshotRetryAtMs = 0L
    private var activeSnapshotToken = 0L
    private var tokenCounter = 0L
    private var sessionCount = 0

    @Synchronized
    fun tick(input: AgentTickInput): AgentTickResult {
        var requestSnapshot = false
        var cancel = false
        var decision: ShotDecision? = null
        var gesture: GesturePlan? = null
        var learned: BallReward? = null
        var over: OverCompleted? = null

        if (input.playing && !wasPlaying) {
            beginSession()
            requestSnapshot = true
        }

        if (!input.playing) {
            if (wasPlaying) {
                wasPlaying = false
                cancel = true
                cycle.reset()
                pending = null
                activeSnapshotToken = 0L
            }
            return AgentTickResult(cancelGestures = cancel)
        }
        wasPlaying = true

        // One snapshot request per session; a failure re-arms after a short delay.
        // Requested even while paused so the first resumed ball can learn safely.
        if (!safetyReady && !snapshotRequested && input.nowMs >= snapshotRetryAtMs) {
            snapshotRequested = true
            activeSnapshotToken = ++tokenCounter
            requestSnapshot = true
        }

        // R6: pause cancels the in-flight sequence and freezes decisions, but the
        // vision thread keeps publishing frames into FrameBus.
        if (input.paused) {
            val step = cycle.onTick(
                nowMs = input.nowMs,
                playing = true,
                paused = true,
                ballVisible = false
            )
            if (step == AgentStep.CANCEL) {
                cancel = true
                pending = null
            }
            return AgentTickResult(
                requestSafetySnapshot = requestSnapshot,
                safetySnapshotToken = if (requestSnapshot) activeSnapshotToken else 0L,
                cancelGestures = cancel
            )
        }

        // Rewards are polled before deciding so the next shot sees the new history.
        val reward = rewardDetector.poll(
            shot = pending?.shot ?: 0,
            timingErrorMs = pending?.timingErrorMs ?: 0
        )
        if (reward != null) {
            val owner = pending
            if (owner != null) {
                if (safetyReady) {
                    brain.policyGradientUpdate(owner.state, reward.shot, reward.reward)
                    learned = reward
                } else {
                    defer(owner.state, reward.shot, reward.reward)
                }
                over = gameState.recordBall(
                    BallOutcome(reward.shot, reward.runs, reward.wicket, owner.timingErrorMs),
                    reward.ballId
                )
            } else {
                // A confirmed delta with no decision behind it is a resync, not a
                // ball: keep the running score honest and never touch the weights.
                gameState.applyConfirmedScore(reward.confirmedScore)
                LogBuffer.w(TAG, "reward without a pending shot ignored (ball ${reward.ballId})")
            }
            pending = null
            cycle.onOutcome()
        }

        val step = cycle.onTick(
            nowMs = input.nowMs,
            playing = true,
            paused = false,
            ballVisible = input.frame != null
        )
        when (step) {
            AgentStep.CANCEL -> {
                cancel = true
                pending = null
            }

            AgentStep.DECIDE -> {
                val frame = input.frame
                if (frame != null) {
                    val state = extractor.extract(frame, input.calibration, gameState.snapshot())
                    val decided = planner.decide(state, strategy.current(), input.calibration)
                    val timing = MeterTiming.errorMs(state[FeatureExtractor.F_METER_POSITION])
                    pending = PendingShot(state, decided.shot, timing)
                    cycle.onDecisionMade(input.nowMs)
                    decision = decided
                    gesture = buildGesture(decided)
                }
            }

            AgentStep.NONE -> Unit
        }

        return AgentTickResult(
            requestSafetySnapshot = requestSnapshot,
            safetySnapshotToken = if (requestSnapshot) activeSnapshotToken else 0L,
            cancelGestures = cancel,
            decision = decision,
            gesture = gesture,
            learnedReward = learned,
            overCompleted = over
        )
    }

    /**
     * Result of [com.cricketai.brain.brain.ModelStore.createSafetySnapshot].
     * A stale token (session already stopped or restarted) is ignored.
     */
    @Synchronized
    fun onSafetySnapshotReady(token: Long, success: Boolean, nowMs: Long) {
        if (token == 0L || token != activeSnapshotToken) {
            LogBuffer.d(TAG, "stale safety snapshot result ignored (token=$token)")
            return
        }
        if (!success) {
            snapshotRequested = false
            snapshotRetryAtMs = nowMs + snapshotRetryMs
            LogBuffer.w(TAG, "safety snapshot failed; retrying in ${snapshotRetryMs}ms")
            return
        }

        safetyReady = true
        val applied = deferred.size
        while (deferred.isNotEmpty()) {
            val update = deferred.removeFirst()
            brain.policyGradientUpdate(update.state, update.shot, update.reward)
        }
        LogBuffer.i(TAG, "safety snapshot ready; applied $applied deferred RL updates")
    }

    /** Confirmed score reading from the score region (2-frame debounce lives in the detector). */
    @Synchronized
    fun feedScore(rawScore: Int): ScoreEvent = rewardDetector.feedScore(rawScore)

    /** Wicket-region observation; true only on the confirming frame. */
    @Synchronized
    fun feedWicket(visible: Boolean): Boolean = rewardDetector.feedWicket(visible)

    /** Arms a zero-run reward for a completed dot ball. */
    @Synchronized
    fun armDotBall() = rewardDetector.armDotBall()

    /** Clears session state (EXIT / service destroy). Weights and GameState survive. */
    @Synchronized
    fun reset() {
        cycle.reset()
        pending = null
        deferred.clear()
        wasPlaying = false
        safetyReady = false
        snapshotRequested = false
        snapshotRetryAtMs = 0L
        activeSnapshotToken = 0L
        extractor.reset()
        rewardDetector.reset(gameState.snapshot().score)
    }

    private fun beginSession() {
        sessionCount++
        cycle.reset()
        pending = null
        deferred.clear()
        safetyReady = false
        snapshotRequested = false
        snapshotRetryAtMs = 0L
        activeSnapshotToken = 0L
        extractor.reset()
        // Never reward a score delta that happened before this session.
        rewardDetector.reset(gameState.snapshot().score)
        LogBuffer.i(TAG, "PLAY session $sessionCount started (safety snapshot required)")
    }

    private fun defer(state: FloatArray, shot: Int, reward: Double) {
        if (deferred.size >= maxDeferredUpdates) {
            deferred.removeFirst()
            LogBuffer.w(TAG, "deferred RL queue full, dropped oldest update")
        }
        deferred.addLast(DeferredUpdate(state.copyOf(), shot, reward))
    }

    private fun buildGesture(decision: ShotDecision): GesturePlan {
        val aim = GestureStroke(
            points = listOf(GesturePoint(decision.aimX, decision.aimY)),
            startTimeMs = 0L,
            durationMs = AIM_TAP_MS
        )
        val shot = GestureStroke(
            points = listOf(GesturePoint(decision.shotX, decision.shotY)),
            startTimeMs = AIM_TAP_MS + AIM_GAP_MS,
            durationMs = decision.tapDurationMs
        )
        return GesturePlan(listOf(aim, shot))
    }

    companion object {
        private const val TAG = "AgentEngine"

        const val MAX_DEFERRED_UPDATES = 8
        const val SNAPSHOT_RETRY_MS = 2000L

        const val AIM_TAP_MS = 40L
        const val AIM_GAP_MS = 30L
    }
}
