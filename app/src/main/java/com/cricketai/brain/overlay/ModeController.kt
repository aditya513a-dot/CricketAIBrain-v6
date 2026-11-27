package com.cricketai.brain.overlay

import android.content.Context
import com.cricketai.brain.accessibility.HumanTouchAccessibilityService
import com.cricketai.brain.agent.FrameBus
import com.cricketai.brain.agent.GameState
import com.cricketai.brain.agent.PlayMenuAction
import com.cricketai.brain.agent.PlayMode
import com.cricketai.brain.agent.RecSampler
import com.cricketai.brain.brain.ImitationBootstrap
import com.cricketai.brain.brain.ModelStore
import com.cricketai.brain.brain.ReflexBrain
import com.cricketai.brain.brain.StrategyConfig
import com.cricketai.brain.brain.TrainingLog
import com.cricketai.brain.core.AppState
import com.cricketai.brain.core.LogBuffer
import com.cricketai.brain.core.Prefs
import com.cricketai.brain.vision.CalibrationData
import java.util.concurrent.Executors

/**
 * Android wiring between the radial menu and the mode machines (Step 8e).
 *
 * PLAY: menu -> AppState.PLAYING -> AgentLoop (already listening on AppState)
 * -> AgentEngine -> first tick requests a ModelStore safety snapshot before any
 * RL update. PAUSE/RESUME go through the accessibility kill switch so the menu
 * and Volume Down always agree (R6). STOP returns to IDLE, which cancels every
 * in-flight gesture (R5) and persists the learned model.
 *
 * REC: menu -> TrainingLog session + RecPadController windows -> IDLE on stop,
 * then imitation training on the IO executor (never on the main thread).
 */
object ModeController {

    private const val TAG = "ModeController"

    private val appState = AppState.shared
    private val ioExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var recPad: RecPadController? = null

    @Volatile
    private var trainingLog: TrainingLog? = null

    @Volatile
    private var listenerInstalled = false

    // ──────────────────────────────────────────────────────────────────
    // PLAY

    @Synchronized
    fun togglePlay(context: Context) {
        ensureListener(context)
        val decision = PlayMode.toggle(appState.current())
        when (decision.action) {
            PlayMenuAction.START -> startPlay(requireContext(context))
            PlayMenuAction.PAUSE -> pausePlay()
            PlayMenuAction.RESUME -> resumePlay()
            PlayMenuAction.BLOCKED -> LogBuffer.w(TAG, decision.reason ?: "PLAY blocked")
            PlayMenuAction.STOP, PlayMenuAction.NONE -> LogBuffer.d(TAG, "PLAY toggle ignored")
        }
    }

    /** Explicit STOP from the menu / EXIT path. */
    @Synchronized
    fun stopPlay(context: Context) {
        ensureListener(context)
        val decision = PlayMode.stop(appState.current())
        if (decision.action != PlayMenuAction.STOP) {
            LogBuffer.d(TAG, decision.reason ?: "No PLAY session to stop")
            return
        }
        // The AgentLoop listener cancels gestures and persists on IDLE.
        appState.transitionTo(AppState.State.IDLE)
        detachVisualAndChip()
        LogBuffer.i(TAG, "PLAY stopped from menu")
    }

    private fun startPlay(context: Context) {
        val service = HumanTouchAccessibilityService.instance
        if (service == null) {
            LogBuffer.w(TAG, "Cannot start PLAY: accessibility service not connected")
            return
        }
        // Clear a stale Volume-Down flag, otherwise the new session starts paused.
        if (service.isPaused()) {
            service.setPaused(false)
            LogBuffer.i(TAG, "Cleared stale Volume-Down pause before PLAY")
        }
        if (!appState.transitionTo(AppState.State.PLAYING)) {
            LogBuffer.w(TAG, "PLAY transition rejected (${appState.current()})")
            return
        }
        attachVisualAndChip(context)
        LogBuffer.i(TAG, "PLAY started from menu; safety snapshot requested by AgentEngine")
    }

    private fun pausePlay() {
        val service = HumanTouchAccessibilityService.instance
        if (service != null) {
            // Drives PauseSync + gesture cancel; vision keeps running (R6).
            service.setPaused(true)
        } else {
            appState.transitionTo(AppState.State.PAUSED)
        }
    }

    private fun resumePlay() {
        val service = HumanTouchAccessibilityService.instance
        if (service != null) {
            service.setPaused(false)
        } else {
            appState.transitionTo(AppState.State.PLAYING)
        }
    }

    // ──────────────────────────────────────────────────────────────────
    // REC

    @Synchronized
    fun toggleRec(context: Context) {
        ensureListener(context)
        when (appState.current()) {
            AppState.State.IDLE -> startRec(context)
            AppState.State.RECORDING -> stopRec(context)
            else -> LogBuffer.w(TAG, "Stop PLAY before starting REC")
        }
    }

    private fun startRec(context: Context) {
        val appContext = requireContext(context)
        val prefs = Prefs.fromContext(appContext)
        if (!CalibrationData.isCalibrated(prefs)) {
            LogBuffer.w(TAG, "Cannot start REC: run CAL first")
            return
        }
        val calibration = CalibrationData.fromPrefs(prefs)
        if (!appState.transitionTo(AppState.State.RECORDING)) {
            LogBuffer.w(TAG, "REC transition rejected (${appState.current()})")
            return
        }

        val log = TrainingLog(appContext)
        log.startSession()
        val state = GameState(Prefs.fromContext(appContext))
        val pad = RecPadController(
            context = appContext,
            trainingLog = log,
            sampler = RecSampler(),
            frameProvider = { FrameBus.latest() },
            snapshotProvider = { state.snapshot() },
            onFeedback = { reward ->
                LogBuffer.d(TAG, "Manual reward recorded: ${reward.shot} -> ${reward.label}")
            }
        )
        trainingLog = log
        recPad = pad
        pad.attach(calibration)

        if (!pad.isAttached()) {
            pad.detach()
            log.endSession()
            trainingLog = null
            recPad = null
            appState.reset()
            LogBuffer.e(TAG, "REC pad failed to attach; REC cancelled")
            return
        }
        attachVisualAndChip(appContext)
        LogBuffer.i(TAG, "REC started (aim + 4 shots + reward pad)")
    }

    private fun stopRec(context: Context) {
        val pad = recPad
        val log = trainingLog
        recPad = null
        trainingLog = null

        pad?.detach()
        log?.endSession()
        appState.transitionTo(AppState.State.IDLE)
        detachVisualAndChip()
        if (log != null) launchImitation(context, log)
        LogBuffer.i(TAG, "REC stopped")
    }

    /**
     * Imitation bootstrap on the IO executor. The active model is loaded first
     * so a fresh [StrategyConfig] can never overwrite a coached strategy.
     */
    private fun launchImitation(context: Context, log: TrainingLog) {
        val appContext = requireContext(context)
        ioExecutor.execute {
            var store: ModelStore? = null
            try {
                val brain = ReflexBrain.getInstance(appContext)
                val strategy = StrategyConfig()
                val modelStore = ModelStore(appContext)
                store = modelStore
                modelStore.loadActive(brain, strategy)

                val samples = log.getAllSamplesAllSessions()
                val applied = ImitationBootstrap.train(brain, samples)
                if (applied > 0) {
                    modelStore.saveActive(brain, strategy, currentMetadata(appContext))
                    modelStore.awaitIdle()
                }
                LogBuffer.i(TAG, "Imitation bootstrap applied $applied steps from ${samples.size} samples")
            } catch (t: Throwable) {
                LogBuffer.e(TAG, "Imitation bootstrap failed", t)
            } finally {
                store?.shutdown()
            }
        }
    }

    // ──────────────────────────────────────────────────────────────────
    // EXIT / cleanup

    @Synchronized
    fun exitAll(context: Context) {
        ensureListener(context)
        if (appState.current() == AppState.State.RECORDING) stopRec(context)
        if (appState.isActive()) stopPlay(context)

        recPad?.detach()
        recPad = null
        trainingLog?.endSession()
        trainingLog = null

        detachVisualAndChip()
        FrameBus.clear()
        appState.reset()
        LogBuffer.i(TAG, "All modes stopped for EXIT")
    }

    // ──────────────────────────────────────────────────────────────────
    // Shared helpers

    private fun ensureListener(context: Context) {
        appContext = requireContext(context)
        if (listenerInstalled) return
        listenerInstalled = true
        appState.addListener(
            AppState.Listener { _, to -> onStateChanged(to) }
        )
    }

    private fun onStateChanged(to: AppState.State) {
        val context = appContext ?: return
        if (to == AppState.State.IDLE || to == AppState.State.CALIBRATING) {
            OverlayManager.detachVisualLayer()
            StatusChipController.dismiss()
            return
        }
        if (StatusChipController.isVisible()) {
            StatusChipController.update(context, to)
        }
    }

    private fun attachVisualAndChip(context: Context) {
        val metrics = context.resources.displayMetrics
        OverlayManager.attachVisualLayer(context, metrics.widthPixels, metrics.heightPixels)
        StatusChipController.show(context)
        StatusChipController.update(context, appState.current())
    }

    private fun detachVisualAndChip() {
        OverlayManager.detachVisualLayer()
        StatusChipController.dismiss()
    }

    private fun currentMetadata(context: Context): ModelStore.ModelMetadata {
        val prefs = Prefs.fromContext(context)
        return ModelStore.ModelMetadata(
            overs = prefs.getInt(Prefs.KEY_OVERS, 0),
            runs = prefs.getInt(Prefs.KEY_RUNS, 0),
            wickets = prefs.getInt(Prefs.KEY_WICKETS, 0),
            learningRate = ReflexBrain.LEARNING_RATE.toFloat(),
            epsilon = ReflexBrain.EPSILON.toFloat(),
            updatedAt = System.currentTimeMillis()
        )
    }

    private fun requireContext(context: Context): Context =
        context.applicationContext ?: context
}
