package com.cricketai.brain.agent

import com.cricketai.brain.brain.FeatureExtractor
import com.cricketai.brain.brain.ReflexBrain
import com.cricketai.brain.brain.StrategyConfig
import com.cricketai.brain.vision.CalRect
import com.cricketai.brain.vision.CalibrationData
import com.cricketai.brain.vision.FrameOcrFeeder
import com.cricketai.brain.vision.OcrTestFrames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.Random

/**
 * Fix 7: the agent must keep playing ball after ball instead of sticking on the
 * first shot, and it must only learn from OCR values that are actually readable.
 */
class MultiBallLoopTest {

    private lateinit var brain: ReflexBrain
    private lateinit var gameState: GameState
    private lateinit var engine: AgentEngine
    private lateinit var calibration: CalibrationData

    @Before
    fun setUp() {
        brain = ReflexBrain(null, 11L)
        gameState = GameState()
        calibration = CalibrationData(
            screenWidth = 64,
            screenHeight = 64,
            aimRegion = CalRect(0, 0, 64, 64),
            scoreRegion = OcrTestFrames.scoreRegion(1),
            wicketRegion = CalRect(44, 44, 60, 60),
            meterRegion = CalRect(0, 0, 64, 10)
        )
        engine = AgentEngine(
            brain = brain,
            gameState = gameState,
            strategy = StrategyConfig(),
            rewardDetector = RewardDetector(),
            extractor = FeatureExtractor(),
            cycle = AgentCycle(),
            random = Random(0L),
            ocrFeeder = FrameOcrFeeder(scoreEveryNFrames = 1, wicketEveryNFrames = 1)
        )
    }

    private fun frame(): GameFrame = OcrTestFrames.blank()

    private fun tick(
        nowMs: Long,
        playing: Boolean = true,
        paused: Boolean = false,
        frame: GameFrame? = frame()
    ): AgentTickResult = engine.tick(
        AgentTickInput(nowMs, playing, paused, frame, calibration)
    )

    private fun readySession(): AgentTickResult {
        val start = tick(0L)
        assertNotNull(start.decision)
        engine.onSafetySnapshotReady(start.safetySnapshotToken, success = true, nowMs = 5L)
        return start
    }

    // ──────────────────────────────────────────────────────────────────────
    // OCR -> reward detector

    @Test
    fun readableScoreDeltaIsLearnedOnTheNextTick() {
        readySession()

        // First reading establishes the baseline, the second pair confirms +4.
        engine.observeFrame(OcrTestFrames.withScore(listOf(5)), calibration)
        engine.observeFrame(OcrTestFrames.withScore(listOf(5)), calibration)
        engine.observeFrame(OcrTestFrames.withScore(listOf(9)), calibration)
        engine.observeFrame(OcrTestFrames.withScore(listOf(9)), calibration)

        val before = brain.snapshotWeights()
        val rewardTick = tick(500L)

        val learned = rewardTick.learnedReward
        assertNotNull("a readable delta must reach the RL update", learned)
        assertEquals(4, learned!!.runs)
        // Baseline 5 followed by a confirmed 9: the running score follows the OCR.
        assertEquals(9, gameState.snapshot().score)
        assertEquals(1, gameState.snapshot().balls)
        assertFalse("weights must move", before.contentEquals(brain.snapshotWeights()))
    }

    @Test
    fun stalePersistedScoreIsResyncedFromOcr() {
        gameState.applyConfirmedScore(40)
        val start = tick(0L)
        engine.onSafetySnapshotReady(start.safetySnapshotToken, success = true, nowMs = 5L)

        // Two identical readings are a confirmed 5, which is below the stale 40.
        engine.observeFrame(OcrTestFrames.withScore(listOf(5)), calibration)
        engine.observeFrame(OcrTestFrames.withScore(listOf(5)), calibration)

        assertEquals(5, gameState.snapshot().score)
        assertEquals(0, gameState.snapshot().balls)
    }

    @Test
    fun unreadableScoreIsNeverFedSoItCannotFakeASpike() {
        readySession()

        val observation = engine.observeFrame(OcrTestFrames.blank(), calibration)
        assertNull("blank score region must not be fed", observation.score)

        val settled = tick(AgentEngine.BALL_WINDOW_MS + 1L)

        assertEquals("no phantom runs", 0, gameState.snapshot().score)
        assertEquals(1, gameState.snapshot().balls)
        assertEquals(0, gameState.snapshot().lastSix.last().runs)
        assertNotNull(settled.learnedReward)
    }

    @Test
    fun wicketObservationReachesGameState() {
        readySession()

        val bright = OcrTestFrames.brighten(frame(), calibration.wicketRegion)
        engine.observeFrame(frame(), calibration)   // calm baseline
        engine.observeFrame(bright, calibration)    // bright frame 1
        engine.observeFrame(bright, calibration)    // bright frame 2 -> confirmed

        tick(500L)

        assertEquals(1, gameState.snapshot().wickets)
        assertEquals(0, gameState.snapshot().ballsSinceWicket)
    }

    // ──────────────────────────────────────────────────────────────────────
    // Multi-ball loop (endOfBall)

    @Test
    fun ballWindowSettlesTheShotAndDecidesTheNextBall() {
        tick(0L)
        assertEquals(0, gameState.snapshot().balls)

        val afterWindow = tick(AgentEngine.BALL_WINDOW_MS)
        assertEquals("the shot must settle as a dot ball", 1, gameState.snapshot().balls)
        assertNotNull("the next delivery must be decided", afterWindow.decision)

        val nextWindow = tick(AgentEngine.BALL_WINDOW_MS * 2)
        assertEquals(2, gameState.snapshot().balls)
        assertNotNull(nextWindow.decision)
    }

    @Test
    fun ballWindowDoesNotSettleBeforeItElapses() {
        tick(0L)

        tick(AgentEngine.BALL_WINDOW_MS - 1L)

        assertEquals(0, gameState.snapshot().balls)
    }

    @Test
    fun confirmedDeltaIsNotDoubleCountedByTheWindow() {
        tick(0L)
        engine.feedScore(0)
        engine.feedScore(0)
        engine.feedScore(3)
        engine.feedScore(3)

        tick(500L)
        assertEquals(3, gameState.snapshot().score)
        assertEquals(1, gameState.snapshot().balls)

        tick(AgentEngine.BALL_WINDOW_MS + 600L)

        assertEquals("no phantom dot ball after a real delta", 1, gameState.snapshot().balls)
        assertEquals(3, gameState.snapshot().score)
    }

    @Test
    fun endOfBallIsIdempotentWhenNothingIsPending() {
        assertNull(engine.endOfBall(100L))

        tick(0L)
        assertNotNull(engine.endOfBall(AgentEngine.BALL_WINDOW_MS + 1L))
        assertNull(engine.endOfBall(AgentEngine.BALL_WINDOW_MS + 2L))
    }

    @Test
    fun pauseDoesNotSettleOrDecide() {
        tick(0L)

        val paused = tick(200L, paused = true)
        assertNull(paused.decision)
        assertEquals(0, gameState.snapshot().balls)

        val resumed = tick(AgentEngine.BALL_WINDOW_MS + 200L)
        assertEquals("a cancelled shot is not a recorded ball", 0, gameState.snapshot().balls)
        assertNotNull(resumed.decision)
    }

    @Test
    fun aFullOverCanBePlayedByTheWindowAlone() {
        assertNotNull(tick(0L).decision)

        var over: OverCompleted? = null
        var now = 0L
        for (ball in 1..6) {
            val settled = tick(now + AgentEngine.BALL_WINDOW_MS)
            if (settled.overCompleted != null) over = settled.overCompleted
            assertEquals("ball $ball must be settled", ball, gameState.snapshot().balls)
            now += AgentEngine.BALL_WINDOW_MS
        }

        assertNotNull("six settled balls must close an over", over)
        assertEquals(6, over!!.lastSix.size)
    }
}
