package com.cricketai.brain.coach

import com.cricketai.brain.brain.ModelStore
import com.cricketai.brain.brain.ReflexBrain
import com.cricketai.brain.brain.StrategyConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class CoachExecutorTest {

    private val validJson = """{"timing_offset_ms": 20, "aggression": 0.8, "shot_bias": {"2":1.0,"3":1.0,"4":1.0,"5":1.0,"6":1.5,"7":1.5,"8":1.0,"9":1.0}}"""

    private fun agentReturning(body: String?): CoachAgent =
        CoachAgent(transport = object : CoachTransport {
            override fun post(url: String, body: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): String? = body
        }, keyProvider = { "key" })

    private fun agentReturningNull(): CoachAgent =
        CoachAgent(transport = object : CoachTransport {
            override fun post(url: String, body: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): String? = null
        }, keyProvider = { "key" })

    // transport returns a raw body that is not valid JSON
    private fun agentReturningGarbage(): CoachAgent =
        CoachAgent(transport = object : CoachTransport {
            override fun post(url: String, body: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): String? = "not json at all"
        }, keyProvider = { "key" })

    @Test
    fun appliesCandidateOnSuccess() {
        val strategy = StrategyConfig()
        val agent = CoachAgent(transport = object : CoachTransport {
            override fun post(url: String, body: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): String? = validJson
        }, keyProvider = { "key" })

        val applied = AtomicBoolean(false)
        val executor = CoachExecutor(
            agent = agent,
            strategy = strategy,
            executor = Executors.newSingleThreadExecutor(),
            onApplied = { applied.set(true) }
        )
        executor.request(CoachRequest(100, 2, 10f, emptyList()))
        // wait for async
        Thread.sleep(200)
        assertTrue(applied.get())
        assertEquals(20, strategy.current().timingOffsetMs)
        assertEquals(0.8, strategy.current().aggression, 1e-9)
    }

    @Test
    fun doesNothingOnNullFetch() {
        val strategy = StrategyConfig()
        val before = strategy.current()
        val executor = CoachExecutor(
            agent = agentReturningNull(),
            strategy = strategy,
            executor = directExecutor()
        )
        executor.request(CoachRequest(0, 0, 0f, emptyList()))
        assertEquals(before, strategy.current())
    }

    @Test
    fun doesNothingOnParseFailure() {
        val strategy = StrategyConfig()
        val before = strategy.current()
        val executor = CoachExecutor(
            agent = agentReturningGarbage(),
            strategy = strategy,
            executor = directExecutor()
        )
        executor.request(CoachRequest(0, 0, 0f, emptyList()))
        assertEquals(before, strategy.current())
    }

    @Test
    fun singleFlightSkipsSecondRequest() {
        val gate = CountDownLatch(1)
        val release = CountDownLatch(1)
        val transport = object : CoachTransport {
            override fun post(url: String, body: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): String? {
                gate.countDown()
                release.await(2, TimeUnit.SECONDS)
                return validJson
            }
        }
        val agent = CoachAgent(transport = transport, keyProvider = { "key" })
        val strategy = StrategyConfig()
        val executor = CoachExecutor(
            agent = agent,
            strategy = strategy,
            executor = Executors.newSingleThreadExecutor()
        )
        executor.request(CoachRequest(0, 0, 0f, emptyList()))
        assertTrue(gate.await(2, TimeUnit.SECONDS))
        // second request while in flight should be skipped (not queued)
        executor.request(CoachRequest(0, 0, 0f, emptyList()))
        assertTrue(executor.isInFlight())
        release.countDown()
        Thread.sleep(200)
        assertFalse(executor.isInFlight())
    }

    @Test
    fun persistsStrategyWhenStoreProvided() {
        val tempDir = Files.createTempDirectory("coach-exec").toFile()
        try {
            val store = ModelStore(tempDir)
            val brain = ReflexBrain(null, 7L)
            store.saveActive(brain, StrategyConfig(), ModelStore.ModelMetadata(0, 0, 0, 0.001f, 0.1f, 1L))
            store.awaitIdle()

            val strategy = StrategyConfig()
            val agent = CoachAgent(transport = object : CoachTransport {
                override fun post(url: String, body: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): String? = validJson
            }, keyProvider = { "key" })

            val executor = CoachExecutor(
                agent = agent,
                strategy = strategy,
                store = store,
                brain = brain,
                executor = directExecutor()
            )
            executor.request(CoachRequest(50, 1, 5f, emptyList()))
            store.awaitIdle()

            // reload strategy from disk
            val reloaded = StrategyConfig()
            store.loadActive(brain, reloaded)
            assertEquals(20, reloaded.current().timingOffsetMs)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun requestOverBuildsRequestFromOver() {
        val strategy = StrategyConfig()
        val agent = CoachAgent(transport = object : CoachTransport {
            override fun post(url: String, body: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): String? = validJson
        }, keyProvider = { "key" })
        val executor = CoachExecutor(agent = agent, strategy = strategy, executor = directExecutor())
        val over = com.cricketai.brain.agent.OverCompleted(
            score = 90, wickets = 2, overs = 10f, lastSix = emptyList()
        )
        executor.requestOver(over)
        assertEquals(20, strategy.current().timingOffsetMs)
    }

    private fun directExecutor(): Executor = Executor { it.run() }
}