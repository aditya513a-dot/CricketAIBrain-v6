package com.cricketai.brain.coach

import com.cricketai.brain.agent.OverCompleted
import com.cricketai.brain.brain.ModelStore
import com.cricketai.brain.brain.ReflexBrain
import com.cricketai.brain.brain.StrategyConfig
import com.cricketai.brain.core.LogBuffer
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single-flight coach orchestrator. Runs on its own single thread, never blocks
 * the agent loop. On over completion the agent loop calls [requestOver]
 * (fire-and-forget); a new over while one call is in flight is skipped.
 */
class CoachExecutor(
    private val agent: CoachAgent,
    private val strategy: StrategyConfig,
    private val store: ModelStore? = null,
    private val brain: ReflexBrain? = null,
    private val executor: Executor = Executors.newSingleThreadExecutor(),
    private val onApplied: ((StrategyConfig.Strategy) -> Unit)? = null
) {

    private val TAG = "CoachExecutor"
    private val inFlight = AtomicBoolean(false)

    fun request(request: CoachRequest) {
        if (!inFlight.compareAndSet(false, true)) {
            LogBuffer.d(TAG, "coach call already in flight; skipping")
            return
        }
        executor.execute {
            try {
                val raw = agent.fetch(request)
                if (raw == null) {
                    LogBuffer.w(TAG, "coach fetch returned null")
                    return@execute
                }
                val json = CoachAgent.parse(raw)
                if (json == null) {
                    LogBuffer.w(TAG, "coach response failed schema validation")
                    return@execute
                }
                val applied = strategy.applyCandidate(json)
                if (!applied) {
                    LogBuffer.w(TAG, "coach candidate rejected by StrategyConfig")
                    return@execute
                }
                if (store != null && brain != null) {
                    val metadata = ModelStore.ModelMetadata(
                        overs = request.overs.toInt().coerceAtLeast(0),
                        runs = request.score,
                        wickets = request.wickets,
                        learningRate = ReflexBrain.LEARNING_RATE.toFloat(),
                        epsilon = ReflexBrain.EPSILON.toFloat(),
                        updatedAt = System.currentTimeMillis()
                    )
                    store.saveActive(brain, strategy, metadata)
                }
                onApplied?.invoke(strategy.current())
                LogBuffer.i(TAG, "coach strategy applied")
            } catch (t: Throwable) {
                LogBuffer.e(TAG, "coach execution failed", t)
            } finally {
                inFlight.set(false)
            }
        }
    }

    fun requestOver(over: OverCompleted) {
        request(
            CoachRequest(
                score = over.score,
                wickets = over.wickets,
                overs = over.overs,
                lastSix = over.lastSix
            )
        )
    }

    fun isInFlight(): Boolean = inFlight.get()
}