package com.cricketai.brain.agent

import com.cricketai.brain.brain.FeatureExtractor
import com.cricketai.brain.brain.ModelStore
import com.cricketai.brain.brain.ReflexBrain
import com.cricketai.brain.brain.StrategyConfig
import com.cricketai.brain.vision.CalRect
import com.cricketai.brain.vision.CalibrationData
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Arrays
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * End-to-end (JVM) check of the Step 8e promise: a PLAY session can never touch
 * the weights before ModelStore has written its safety snapshot.
 *
 * The Android AgentLoop is replaced by this tiny shell that performs exactly the
 * same three steps: tick -> createSafetySnapshot -> onSafetySnapshotReady.
 */
class PlaySessionSafetyTest {

    private lateinit var tempDir: File
    private lateinit var brain: ReflexBrain
    private lateinit var store: ModelStore
    private lateinit var gameState: GameState
    private lateinit var engine: AgentEngine
    private lateinit var calibration: CalibrationData

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("play-safety-test").toFile()
        brain = ReflexBrain(null, 17L)
        store = ModelStore(tempDir)
        gameState = GameState()
        calibration = CalibrationData(
            screenWidth = 64,
            screenHeight = 64,
            aimRegion = CalRect(0, 0, 64, 64),
            scoreRegion = CalRect(0, 0, 16, 16),
            wicketRegion = CalRect(0, 0, 16, 16),
            meterRegion = CalRect(0, 0, 64, 12)
        )
        engine = AgentEngine(
            brain = brain,
            gameState = gameState,
            strategy = StrategyConfig(),
            rewardDetector = RewardDetector(),
            extractor = FeatureExtractor(),
            cycle = AgentCycle(),
            random = Random(3L)
        )
    }

    @After
    fun tearDown() {
        store.shutdown()
        tempDir.deleteRecursively()
    }

    private fun frame(): GameFrame {
        val width = 64
        val height = 64
        val stride = width * 4
        val pixels = ByteArray(stride * height)
        val offset = 4 * stride + 32 * 4
        pixels[offset] = 0xFF.toByte()
        pixels[offset + 3] = 0xFF.toByte()
        return GameFrame(width, height, stride, pixels, 0L)
    }

    private fun tick(
        nowMs: Long,
        playing: Boolean = true,
        paused: Boolean = false,
        frame: GameFrame? = null
    ): AgentTickResult = engine.tick(AgentTickInput(nowMs, playing, paused, frame, calibration))

    private fun runSnapshot(token: Long): File? {
        val latch = CountDownLatch(1)
        var result: File? = null
        store.createSafetySnapshot(brain) { dir ->
            result = dir
            engine.onSafetySnapshotReady(token, success = dir != null, nowMs = 20L)
            latch.countDown()
        }
        assertTrue("snapshot callback timed out", latch.await(3, TimeUnit.SECONDS))
        store.awaitIdle()
        return result
    }

    private fun feedRuns(total: Int) {
        engine.feedScore(0)
        engine.feedScore(0)
        engine.feedScore(total)
        engine.feedScore(total)
    }

    @Test
    fun safetySnapshotIsWrittenBeforeTheFirstRlUpdate() {
        val start = tick(0L)
        assertTrue(start.requestSafetySnapshot)
        assertTrue(store.listSafetySnapshots().isEmpty())

        val snapshotDir = runSnapshot(start.safetySnapshotToken)
        assertNotNull("snapshot must succeed on a writable dir", snapshotDir)
        assertTrue(File(snapshotDir!!, "weights.bin").isFile)
        assertEqualsOneSnapshot()

        val decision = tick(100L, frame = frame())
        assertNotNull(decision.decision)

        feedRuns(4)
        val before = brain.snapshotWeights()
        val rewardTick = tick(500L, frame = frame())

        assertNotNull("snapshot is ready, so the update applies immediately", rewardTick.learnedReward)
        assertEquals(4, rewardTick.learnedReward!!.runs)
        assertFalse(Arrays.equals(before, brain.snapshotWeights()))
        assertEquals(4, gameState.snapshot().score)
    }

    @Test
    fun failedSnapshotKeepsRlDeferredAndWritesNoSnapshot() {
        val start = tick(0L)
        assertTrue(start.requestSafetySnapshot)

        // Simulate a failed snapshot callback (IO error / store shutdown).
        engine.onSafetySnapshotReady(start.safetySnapshotToken, success = false, nowMs = 100L)
        assertTrue(store.listSafetySnapshots().isEmpty())

        assertNotNull(tick(200L, frame = frame()).decision)
        feedRuns(4)
        val before = brain.snapshotWeights()
        val rewardTick = tick(600L, frame = frame())

        assertNull("no snapshot means no RL update", rewardTick.learnedReward)
        assertTrue("weights must stay untouched", Arrays.equals(before, brain.snapshotWeights()))
        assertEquals("score bookkeeping still happens", 4, gameState.snapshot().score)
    }

    @Test
    fun pauseDoesNotRequestASecondSnapshotForTheSameSession() {
        val start = tick(0L)
        engine.onSafetySnapshotReady(start.safetySnapshotToken, success = true, nowMs = 10L)

        val paused = tick(33L, paused = true)
        assertFalse("pause must reuse the session snapshot", paused.requestSafetySnapshot)

        val resumed = tick(66L, frame = frame())
        assertFalse(resumed.requestSafetySnapshot)
        assertNotNull("resume decides again", resumed.decision)
    }

    @Test
    fun stopAndRestartRequiresAFreshSnapshot() {
        val first = tick(0L)
        engine.onSafetySnapshotReady(first.safetySnapshotToken, success = true, nowMs = 10L)

        val stopped = tick(100L, playing = false)
        assertTrue(stopped.cancelGestures)

        val restarted = tick(200L, frame = frame())
        assertTrue(restarted.requestSafetySnapshot)
        assertTrue(restarted.safetySnapshotToken > first.safetySnapshotToken)
    }

    private fun assertEqualsOneSnapshot() {
        assertTrue(
            "expected exactly one safety snapshot, found ${store.listSafetySnapshots().size}",
            store.listSafetySnapshots().size == 1
        )
    }
}
