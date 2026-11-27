package com.cricketai.brain.agent

import com.cricketai.brain.brain.FeatureExtractor
import com.cricketai.brain.brain.ReflexBrain
import com.cricketai.brain.brain.StrategyConfig
import com.cricketai.brain.vision.CalRect
import com.cricketai.brain.vision.CalibrationData
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Random

class AgentEngineTest {

    private lateinit var brain: ReflexBrain
    private lateinit var gameState: GameState
    private lateinit var engine: AgentEngine
    private lateinit var calibration: CalibrationData

    @Before
    fun setUp() {
        brain = ReflexBrain(null, 7L)
        gameState = GameState()
        calibration = CalibrationData(
            screenWidth = 64,
            screenHeight = 64,
            aimRegion = CalRect(0, 0, 64, 64),
            scoreRegion = CalRect(0, 0, 16, 16),
            wicketRegion = CalRect(0, 0, 16, 16),
            meterRegion = CalRect(0, 0, 64, 10)
        )
        engine = AgentEngine(
            brain = brain,
            gameState = gameState,
            strategy = StrategyConfig(),
            rewardDetector = RewardDetector(),
            extractor = FeatureExtractor(),
            cycle = AgentCycle(),
            random = Random(0L)
        )
    }

    /** 64x64 frame with one saturated meter pixel, so the meter position is deterministic. */
    private fun frame(meterX: Int = 32): GameFrame {
        val width = 64
        val height = 64
        val stride = width * 4
        val pixels = ByteArray(stride * height)
        val x = meterX.coerceIn(0, width - 1)
        val offset = 4 * stride + x * 4
        pixels[offset] = 0xFF.toByte() // R
        pixels[offset + 1] = 0
        pixels[offset + 2] = 0
        pixels[offset + 3] = 0xFF.toByte() // A
        return GameFrame(width, height, stride, pixels, 0L)
    }

    private fun tick(
        nowMs: Long,
        playing: Boolean = true,
        paused: Boolean = false,
        frame: GameFrame? = null
    ): AgentTickResult = engine.tick(
        AgentTickInput(nowMs, playing, paused, frame, calibration)
    )

    // ──────────────────────────────────────────────────────────────────────
    // Session lifecycle

    @Test
    fun notPlayingDoesNothing() {
        val result = tick(0L, playing = false, frame = frame())

        assertFalse(result.requestSafetySnapshot)
        assertFalse(result.cancelGestures)
        assertNull(result.decision)
        assertNull(result.gesture)
        assertNull(result.learnedReward)
    }

    @Test
    fun playStartRequestsExactlyOneSafetySnapshot() {
        val first = tick(0L)
        assertTrue(first.requestSafetySnapshot)
        assertTrue(first.safetySnapshotToken > 0L)

        val second = tick(33L)
        assertFalse(second.requestSafetySnapshot)
        assertEquals(0L, second.safetySnapshotToken)
    }

    @Test
    fun pausedFirstTickStillRequestsSnapshotWithAToken() {
        val result = tick(0L, paused = true)

        assertTrue(result.requestSafetySnapshot)
        assertTrue(result.safetySnapshotToken > 0L)
        assertTrue(result.cancelGestures)
    }

    @Test
    fun leavingPlayCancelsAndANewSessionRequestsANewSnapshot() {
        val first = tick(0L, frame = frame())
        assertTrue(first.requestSafetySnapshot)

        val stopped = tick(100L, playing = false)
        assertTrue(stopped.cancelGestures)

        val restarted = tick(200L, frame = frame())
        assertTrue(restarted.requestSafetySnapshot)
        assertTrue(restarted.safetySnapshotToken > first.safetySnapshotToken)
    }

    // ──────────────────────────────────────────────────────────────────────
    // Decisions and gestures

    @Test
    fun decideBuildsATwoStrokeGestureInsideTheAimRegion() {
        val start = tick(0L)
        assertTrue(start.requestSafetySnapshot)

        val result = tick(100L, frame = frame())

        val decision = result.decision
        val gesture = result.gesture
        assertNotNull(decision)
        assertNotNull(gesture)
        val resolvedDecision = decision!!
        val resolvedGesture = gesture!!
        assertTrue(ReflexBrain.ACTIONS.contains(resolvedDecision.shot))

        assertEquals(2, resolvedGesture.strokes.size)
        val aim = resolvedGesture.strokes[0]
        val shot = resolvedGesture.strokes[1]
        assertEquals(0L, aim.startTimeMs)
        assertEquals(AgentEngine.AIM_TAP_MS, aim.durationMs)
        assertEquals(AgentEngine.AIM_TAP_MS + AgentEngine.AIM_GAP_MS, shot.startTimeMs)
        assertTrue(shot.durationMs in ShotPlanner.MIN_TAP_MS..ShotPlanner.MAX_TAP_MS)

        assertEquals(32f, aim.points[0].x, 1e-3f)
        assertEquals(32f, aim.points[0].y, 1e-3f)
        assertTrue(shot.points[0].x in 0f..64f)
        assertTrue(shot.points[0].y in 0f..64f)
    }

    @Test
    fun onlyOneDecisionPerBall() {
        tick(0L)
        assertNotNull(tick(100L, frame = frame()).decision)

        // Still AWAITING_OUTCOME: a second frame must not trigger a second tap.
        assertNull(tick(200L, frame = frame()).decision)
        assertNull(tick(400L, frame = frame()).decision)
    }

    @Test
    fun noFrameMeansNoDecision() {
        tick(0L)
        assertNull(tick(100L, frame = null).decision)
        assertNull(tick(200L, frame = null).decision)
    }

    @Test
    fun pauseCancelsOnceThenResumeDecidesAgain() {
        tick(0L)
        assertNotNull(tick(100L, frame = frame()).decision)

        val pausedFirst = tick(200L, paused = true, frame = frame())
        assertTrue(pausedFirst.cancelGestures)
        assertNull(pausedFirst.decision)

        val pausedAgain = tick(300L, paused = true, frame = frame())
        assertFalse(pausedAgain.cancelGestures)
        assertNull(pausedAgain.decision)

        val resumed = tick(1400L, frame = frame())
        assertNotNull(resumed.decision)
    }

    // ──────────────────────────────────────────────────────────────────────
    // Safety snapshot gate for RL

    @Test
    fun rewardIsDeferredUntilTheSafetySnapshotIsReady() {
        val start = tick(0L, frame = frame())
        val token = start.safetySnapshotToken
        val before = brain.snapshotWeights()

        engine.feedScore(0)
        engine.feedScore(0)
        engine.feedScore(4)
        engine.feedScore(4)

        val rewardTick = tick(500L, frame = frame())

        assertNull("RL must wait for the snapshot", rewardTick.learnedReward)
        assertEquals(4, gameState.snapshot().score)
        assertEquals(1, gameState.snapshot().balls)
        assertArrayEquals(before, brain.snapshotWeights(), 0f)

        engine.onSafetySnapshotReady(token, success = true, nowMs = 600L)

        assertFalse(
            "deferred update must be applied once the snapshot exists",
            before.contentEquals(brain.snapshotWeights())
        )
    }

    @Test
    fun rewardLearnsImmediatelyAfterTheSnapshotIsReady() {
        val start = tick(0L, frame = frame())
        engine.onSafetySnapshotReady(start.safetySnapshotToken, success = true, nowMs = 10L)

        engine.feedScore(0)
        engine.feedScore(0)
        engine.feedScore(3)
        engine.feedScore(3)
        val before = brain.snapshotWeights()

        val rewardTick = tick(500L, frame = frame())

        assertNotNull(rewardTick.learnedReward)
        assertEquals(3, rewardTick.learnedReward!!.runs)
        assertFalse(before.contentEquals(brain.snapshotWeights()))
    }

    @Test
    fun staleSnapshotTokenFromAnOldSessionIsIgnored() {
        val first = tick(0L, frame = frame())
        tick(100L, playing = false)
        val second = tick(200L, frame = frame())

        // A late callback for the previous session must not unlock RL.
        engine.onSafetySnapshotReady(first.safetySnapshotToken, success = true, nowMs = 300L)

        engine.feedScore(0)
        engine.feedScore(0)
        engine.feedScore(2)
        engine.feedScore(2)
        val deferred = tick(500L, frame = frame())
        assertNull(deferred.learnedReward)
        assertEquals(2, gameState.snapshot().score)

        val beforeDrain = brain.snapshotWeights()
        engine.onSafetySnapshotReady(second.safetySnapshotToken, success = true, nowMs = 600L)
        assertFalse(beforeDrain.contentEquals(brain.snapshotWeights()))
    }

    @Test
    fun snapshotFailureRetriesAfterTheBackoff() {
        val first = tick(0L)
        engine.onSafetySnapshotReady(first.safetySnapshotToken, success = false, nowMs = 100L)

        assertFalse(tick(1000L).requestSafetySnapshot)

        val retry = tick(2100L)
        assertTrue(retry.requestSafetySnapshot)
        assertTrue(retry.safetySnapshotToken > first.safetySnapshotToken)
    }

    // ──────────────────────────────────────────────────────────────────────
    // Reward bookkeeping

    @Test
    fun strayRewardSyncsScoreWithoutLearning() {
        tick(0L) // no frame -> no pending shot
        engine.feedScore(0)
        engine.feedScore(0)
        engine.feedScore(6)
        engine.feedScore(6)
        val before = brain.snapshotWeights()

        val result = tick(500L)

        assertNull(result.learnedReward)
        assertEquals(6, gameState.snapshot().score)
        assertEquals(0, gameState.snapshot().balls)
        assertArrayEquals(before, brain.snapshotWeights(), 0f)
    }

    @Test
    fun dotBallIsRecordedAsAZeroRunBall() {
        tick(0L, frame = frame())
        engine.armDotBall()

        tick(500L, frame = frame())

        val snapshot = gameState.snapshot()
        assertEquals(0, snapshot.score)
        assertEquals(1, snapshot.balls)
        assertEquals(0, snapshot.lastSix.last().runs)
        assertFalse(snapshot.lastSix.last().wicket)
    }

    @Test
    fun confirmedWicketUpdatesGameState() {
        tick(0L, frame = frame())

        assertFalse(engine.feedWicket(true))
        assertTrue(engine.feedWicket(true))

        tick(500L, frame = frame())

        assertEquals(1, gameState.snapshot().wickets)
        assertEquals(0, gameState.snapshot().ballsSinceWicket)
    }

    @Test
    fun meterPositionBecomesTheSignedTimingError() {
        tick(0L, frame = frame(meterX = 0))
        engine.armDotBall()

        tick(500L, frame = frame(meterX = 0))

        assertEquals(-MeterTiming.MAX_ERROR_MS, gameState.snapshot().lastSix.last().timingErrorMs)
    }

    @Test
    fun sixRewardedBallsCompleteAnOver() {
        var now = 0L
        var over: OverCompleted? = null

        for (ball in 1..6) {
            assertNotNull("ball $ball must decide", tick(now, frame = frame()).decision)
            if (ball == 1) {
                // Establish the pre-match baseline before the first run.
                engine.feedScore(0)
                engine.feedScore(0)
            }
            engine.feedScore(ball)
            engine.feedScore(ball)

            val rewardTick = tick(now + 500, frame = frame())
            if (rewardTick.overCompleted != null) over = rewardTick.overCompleted
            now += 2000
        }

        assertNotNull(over)
        val summary = over!!
        assertEquals(6, summary.lastSix.size)
        assertEquals(6, gameState.snapshot().score)
        assertEquals(6, gameState.snapshot().balls)
        assertEquals(1f, summary.overs, 1e-4f)
    }

    @Test
    fun resetClearsTheSessionAndAllowsAFreshStart() {
        tick(0L, frame = frame())
        engine.reset()

        assertFalse(tick(100L, playing = false).cancelGestures)

        val restarted = tick(200L, frame = frame())
        assertTrue(restarted.requestSafetySnapshot)
        assertNotNull(restarted.decision)
    }
}

class MeterTimingTest {

    @Test
    fun centreIsNeutral() {
        assertEquals(0, MeterTiming.errorMs(MeterTiming.IDEAL_POSITION))
    }

    @Test
    fun edgesClampToTheFullError() {
        assertEquals(-MeterTiming.MAX_ERROR_MS, MeterTiming.errorMs(0f))
        assertEquals(MeterTiming.MAX_ERROR_MS, MeterTiming.errorMs(1f))
    }

    @Test
    fun quarterPositionIsHalfTheError() {
        assertEquals(-50, MeterTiming.errorMs(0.25f))
        assertEquals(50, MeterTiming.errorMs(0.75f))
    }

    @Test
    fun nonFinitePositionIsNeutral() {
        assertEquals(0, MeterTiming.errorMs(Float.NaN))
        assertEquals(0, MeterTiming.errorMs(Float.POSITIVE_INFINITY))
    }
}
