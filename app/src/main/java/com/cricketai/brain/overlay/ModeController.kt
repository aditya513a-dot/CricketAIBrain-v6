package com.cricketai.brain.overlay

import android.content.Context
import android.content.Intent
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
import com.cricketai.brain.vision.ProjectionRequestActivity
import com.cricketai.brain.vision.VisionEngine
import com.cricketai.brain.vision.VisionState
import java.util.concurrent.Executors

/**
 * Android wiring between the radial menu and the mode machines (Step 8e).
 *
 * PLAY: menu -> AppState.PLAYING -> projection consent (only when vision is not
 * already running) -> VisionEngine foreground service -> AgentLoop (already
 * listening on AppState) -> AgentEngine -> first tick requests a ModelStore safety
 * snapshot before any RL update. PAUSE/RESUME go through the accessibility kill
 * switch so the menu and Volume Down always agree (R6). STOP returns to IDLE,
 * which cancels every in-flight gesture (R5), persists the learned model and
 * releases MediaProjection with its notification.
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
        stopVision(requireContext(context))
        detachVisualAndChip()
        LogBuffer.i(TAG, "PLAY stopped from menu")
    }

    /**
     * Releases MediaProjection and its foreground notification. A no-op when no
     * capture session exists, so every stop path can call it unconditionally.
     */
    private fun stopVision(context: Context) {
        VisionState.markStopped()
        try {
            context.stopService(Intent(context, VisionEngine::class.java))
        } catch (t: Throwable) {
            // A missing service must never break the STOP path.
            LogBuffer.e(TAG, "could not stop VisionEngine", t)
        }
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
        requestVision(requireContext(context))
        LogBuffer.i(TAG, "PLAY started from menu; vision requested, snapshot by AgentEngine")
    }

    /**
     * PLAY is useless without frames, so the MediaProjection consent gate is part
     * of starting a session. [VisionState] makes this idempotent: an open dialog
     * or a running capture is never duplicated, because the consent token is
     * single-use on Android 14+.
     */
    private fun requestVision(context: Context) {
        if (VisionState.isRunning()) {
            LogBuffer.d(TAG, "vision already running; no consent needed")
            return
        }
        if (!VisionState.markRequesting()) {
            LogBuffer.d(TAG, "projection consent already pending")
            return
        }
        try {
            // The overlay tap just happened, so the SYSTEM_ALERT_WINDOW exemption
            // lets us start the transparent consent Activity from this context.
            context.startActivity(
                Intent(context, ProjectionRequestActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            LogBuffer.i(TAG, "projection consent requested")
        } catch (t: Throwable) {
            // Never leave PLAY running with a badge but no vision.
            VisionState.markStopped()
            LogBuffer.e(TAG, "could not launch projection consent", t)
            appState.reset()
        }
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

        // Covers the IDLE-but-capturing edge case: stopService is a no-op otherwise.
        stopVision(requireContext(context))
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
