package com.cricketai.brain.agent

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.cricketai.brain.accessibility.HumanTouchAccessibilityService
import com.cricketai.brain.brain.ModelStore
import com.cricketai.brain.brain.ReflexBrain
import com.cricketai.brain.brain.StrategyConfig
import com.cricketai.brain.coach.CoachAgent
import com.cricketai.brain.coach.CoachExecutor
import com.cricketai.brain.coach.OkHttpTransport
import com.cricketai.brain.core.SecureKeyStore
import com.cricketai.brain.core.AppState
import com.cricketai.brain.core.LogBuffer
import com.cricketai.brain.core.Prefs
import com.cricketai.brain.overlay.StatusChipController
import com.cricketai.brain.vision.CalibrationData

/**
 * The only way the agent can touch the screen. Keeping this an interface means
 * [AgentEngine] stays pure and the shell can be swapped in tests.
 */
interface GestureSink {
    fun dispatch(plan: GesturePlan, onFinished: ((Boolean) -> Unit)? = null)
    fun cancelAll()
    fun isPaused(): Boolean
}

/** Production sink: every sequence goes through the R5 token guard in the service. */
class AccessibilityGestureSink(
    private val service: HumanTouchAccessibilityService
) : GestureSink {

    override fun dispatch(plan: GesturePlan, onFinished: ((Boolean) -> Unit)?) {
        service.dispatchPlan(plan, onFinished)
    }

    override fun cancelAll() {
        service.cancelAllGestures()
    }

    override fun isPaused(): Boolean = service.isPaused()
}

/**
 * Android shell for [AgentEngine].
 *
 * Owns one HandlerThread ("AgentThread") and a 30 FPS self-rescheduling tick.
 * All heavy work (brain load, model load, calibration read, snapshot IO) happens
 * on that thread or the ModelStore IO thread, never on the main thread.
 *
 * Lifecycle:
 *  - [attach] registers the AppState listener; PLAYING starts the thread,
 *    IDLE/CALIBRATING/RECORDING stops it, PAUSED keeps it alive so resume is instant.
 *  - [release] removes the listener, stops the thread and shuts the store down.
 */
class AgentLoop(
    context: Context,
    private val sink: GestureSink,
    private val appState: AppState = AppState.shared
) {

    private val appContext = context.applicationContext ?: context

    private val stateListener = AppState.Listener { _, to ->
        when (to) {
            AppState.State.PLAYING -> start()
            AppState.State.IDLE,
            AppState.State.CALIBRATING,
            AppState.State.RECORDING -> stop()
            // Pause keeps the thread running: R6 resume must be instant and the
            // vision side is never stopped by a pause.
            AppState.State.PAUSED -> Unit
        }
    }

    @Volatile
    private var attached = false

    @Volatile
    private var running = false

    @Volatile
    private var generation = 0

    @Volatile
    private var thread: HandlerThread? = null

    @Volatile
    private var handler: Handler? = null

    @Volatile
    private var engine: AgentEngine? = null

    @Volatile
    private var brain: ReflexBrain? = null

    @Volatile
    private var store: ModelStore? = null

    @Volatile
    private var strategy: StrategyConfig? = null

    @Volatile
    private var coachExecutor: CoachExecutor? = null

    @Volatile
    private var matchState: GameState? = null

    @Volatile
    private var calibration: CalibrationData? = null

    @Volatile
    private var calibrationDirty = true

    /**
     * True while the game shows a delivery/length prompt instead of a batting
     * shot; the planner then maps the coach aggression onto a physical shot
     * button (B = Yorker, A = Full, X = Good, Y = Short) and aims through the
     * calibrated AIM stick.
     */
    @Volatile
    private var deliveryMode = false

    fun setDeliveryMode(active: Boolean) {
        deliveryMode = active
    }

    fun attach() {
        if (attached) return
        attached = true
        appState.addListener(stateListener)
        if (appState.current() == AppState.State.PLAYING) start()
    }

    @Synchronized
    fun start() {
        if (running) return
        running = true
        calibrationDirty = true
        val gen = ++generation
        val worker = HandlerThread("AgentThread").apply { start() }
        val workerHandler = Handler(worker.looper)
        thread = worker
        handler = workerHandler
        workerHandler.post { tick(gen) }
        LogBuffer.i(TAG, "AgentLoop started")
    }

    @Synchronized
    fun stop() {
        if (!running && thread == null) {
            persistActive()
            return
        }
        running = false
        generation++
        handler?.removeCallbacksAndMessages(null)
        handler = null
        thread?.quitSafely()
        thread = null
        engine?.reset()
        // R5: a mode change invalidates every in-flight sequence even if the
        // agent thread never gets another tick to report the cancel.
        sink.cancelAll()
        FrameBus.clear()
        persistActive()
        LogBuffer.i(TAG, "AgentLoop stopped")
    }

    @Synchronized
    fun release() {
        appState.removeListener(stateListener)
        attached = false
        stop()
        store?.shutdown()
        store = null
        engine = null
        coachExecutor = null
        brain = null
        strategy = null
        matchState = null
        calibration = null
        LogBuffer.i(TAG, "AgentLoop released")
    }

    private fun tick(gen: Int) {
        if (gen != generation || !running) return
        val workerHandler = handler ?: return

        try {
            val now = SystemClock.elapsedRealtime()
            val core = ensureEngine()
            val state = appState.current()
            // PAUSED is still an active PLAY session: pause freezes decisions but
            // must not reset the session (or its snapshot / deferred RL queue).
            val tickState = TickStateResolver.resolve(state, sink.isPaused())
            val currentCalibration = calibration ?: CalibrationData.DEFAULT
            val frame = FrameBus.latest()

            // OCR the calibrated score/wicket regions on the agent thread. The
            // feeder throttles itself, and unreadable regions are never fed, so a
            // bad frame cannot fake a score spike.
            if (tickState.playing && !tickState.paused && frame != null) {
                core.observeFrame(frame, currentCalibration)
            }

            val result = core.tick(
                AgentTickInput(
                    nowMs = now,
                    playing = tickState.playing,
                    paused = tickState.paused,
                    frame = frame,
                    calibration = currentCalibration,
                    delivery = deliveryMode
                )
            )

            if (result.cancelGestures) sink.cancelAll()

            if (result.requestSafetySnapshot) {
                requestSafetySnapshot(core, result.safetySnapshotToken, workerHandler, now)
            }

            result.gesture?.let { sink.dispatch(it) }
            result.learnedReward?.let {
                LogBuffer.d(TAG, "learned shot ${it.shot} runs=${it.runs} reward=${it.reward}")
                StatusChipController.refresh(appContext, state)
            }
            result.overCompleted?.let {
                LogBuffer.i(TAG, "over complete: ${it.score}/${it.wickets} in ${it.overs}")
                coachExecutor?.requestOver(it)
            }
        } catch (t: Throwable) {
            // A broken tick must never kill the agent thread.
            LogBuffer.e(TAG, "agent tick failed", t)
        }

        workerHandler.postDelayed({ tick(gen) }, TICK_INTERVAL_MS)
    }

    private fun requestSafetySnapshot(
        core: AgentEngine,
        token: Long,
        workerHandler: Handler,
        nowMs: Long
    ) {
        val brainRef = brain
        val storeRef = store
        if (brainRef == null || storeRef == null) {
            core.onSafetySnapshotReady(token, success = false, nowMs = nowMs)
            return
        }
        storeRef.createSafetySnapshot(brainRef) { snapshot ->
            // Hop back onto the agent thread: the engine is single-threaded.
            workerHandler.post {
                core.onSafetySnapshotReady(
                    token = token,
                    success = snapshot != null,
                    nowMs = SystemClock.elapsedRealtime()
                )
            }
        }
    }

    private fun ensureEngine(): AgentEngine {
        engine?.let {
            if (calibrationDirty) refreshCalibration()
            return it
        }

        val brainRef = ReflexBrain.getInstance(appContext)
        val strategyRef = StrategyConfig()
        val stateRef = GameState(Prefs.fromContext(appContext))
        val storeRef = ModelStore(appContext)
        // Active model (if any) wins over the bootstrap weights.
        storeRef.loadActive(brainRef, strategyRef)

        brain = brainRef
        store = storeRef
        strategy = strategyRef
        matchState = stateRef
        calibration = CalibrationData.fromPrefs(Prefs.fromContext(appContext))
        calibrationDirty = false

        val secureStore = SecureKeyStore(appContext)
        coachExecutor = CoachExecutor(
            agent = CoachAgent(
                transport = OkHttpTransport(),
                keyProvider = { secureStore.getCoachKey() }
            ),
            strategy = strategyRef,
            store = storeRef,
            brain = brainRef
        )

        return AgentEngine(brainRef, stateRef, strategyRef).also { engine = it }
    }

    /**
     * Persists the learned weights when a PLAY session ends. This is the only
     * place that has the live [StrategyConfig], so the coached strategy is kept
     * instead of overwritten by a fresh default.
     */
    private fun persistActive() {
        val brainRef = brain ?: return
        val strategyRef = strategy ?: return
        val stateRef = matchState ?: return
        val storeRef = store ?: return
        val snapshot = stateRef.snapshot()
        try {
            storeRef.saveActive(
                brainRef,
                strategyRef,
                ModelStore.ModelMetadata(
                    overs = snapshot.balls / GameState.BALLS_PER_OVER,
                    runs = snapshot.score,
                    wickets = snapshot.wickets,
                    learningRate = ReflexBrain.LEARNING_RATE.toFloat(),
                    epsilon = ReflexBrain.EPSILON.toFloat(),
                    updatedAt = System.currentTimeMillis()
                )
            )
        } catch (t: Throwable) {
            // A shut-down store must never crash a mode transition.
            LogBuffer.e(TAG, "Could not persist active model", t)
        }
    }

    private fun refreshCalibration() {
        calibration = CalibrationData.fromPrefs(Prefs.fromContext(appContext))
        calibrationDirty = false
    }

    companion object {
        private const val TAG = "AgentLoop"

        /** 30 FPS shell cadence; decisions are still gated to one per ball. */
        const val TICK_INTERVAL_MS = 33L
    }
}
