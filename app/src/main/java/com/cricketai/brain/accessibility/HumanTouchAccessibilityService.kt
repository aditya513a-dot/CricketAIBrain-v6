package com.cricketai.brain.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import com.cricketai.brain.agent.AccessibilityGestureSink
import com.cricketai.brain.agent.AgentLoop
import com.cricketai.brain.agent.GesturePlan
import com.cricketai.brain.agent.GesturePoint
import com.cricketai.brain.agent.GestureSequencer
import com.cricketai.brain.agent.GestureStroke
import com.cricketai.brain.core.AppState
import com.cricketai.brain.core.LogBuffer
import com.cricketai.brain.core.PauseSync
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Sole owner of touch dispatch (Hard Rules R1/R2: overlays are never made
 * touchable or non-touchable around a gesture; dispatchGesture bypasses them).
 *
 * Volume Down is the R6 kill switch: it toggles pause and invalidates every
 * in-flight sequence token. Vision is not touched here and keeps running.
 */
class HumanTouchAccessibilityService : AccessibilityService() {

    fun interface PauseListener {
        fun onPauseChanged(paused: Boolean)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sequencer = GestureSequencer()
    private val pauseListeners = CopyOnWriteArrayList<PauseListener>()

    @Volatile
    private var paused = false

    /** Owns the HandlerThread decision loop; created once the service connects. */
    @Volatile
    private var agentLoop: AgentLoop? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        paused = false
        instance = this
        LogBuffer.i(TAG, "Accessibility service connected")

        if (agentLoop == null) {
            agentLoop = AgentLoop(this, AccessibilityGestureSink(this)).also { it.attach() }
            LogBuffer.i(TAG, "AgentLoop attached to accessibility service")
        }

        if (com.cricketai.brain.overlay.OverlayManager.hasOverlayPermission(this)) {
            com.cricketai.brain.overlay.BubbleController.show(this)
            LogBuffer.i(TAG, "Overlay permission granted; bubble shown on service connect")
        } else {
            LogBuffer.w(TAG, "Overlay permission missing on service connect; bubble not shown")
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Window content is never inspected; vision uses MediaProjection instead.
    }

    override fun onInterrupt() {
        cancelAllGestures()
        com.cricketai.brain.overlay.BubbleController.dismiss()
        com.cricketai.brain.overlay.OverlayManager.detachAll()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            setPaused(!paused)
        }
        // Consume down and up so the system volume panel never opens.
        return true
    }

    fun isPaused(): Boolean = paused

    fun togglePaused(): Boolean {
        setPaused(!paused)
        return paused
    }

    fun setPaused(value: Boolean) {
        if (paused == value) return
        paused = value
        if (paused) cancelAllGestures()

        // R6 also drives the shared state machine so the agent thread, the menu
        // and the overlays all see the same PLAYING/PAUSED truth.
        val target = PauseSync.nextState(AppState.shared.current(), paused)
        if (target != null) {
            AppState.shared.transitionTo(target)
        }

        LogBuffer.i(TAG, if (paused) "Paused by Volume Down" else "Resumed by Volume Down")
        for (listener in pauseListeners) {
            try {
                listener.onPauseChanged(paused)
            } catch (t: Throwable) {
                // A broken listener must never break the kill switch.
                LogBuffer.e(TAG, "pause listener failed", t)
            }
        }
    }

    fun addPauseListener(listener: PauseListener): Boolean = pauseListeners.addIfAbsent(listener)

    fun removePauseListener(listener: PauseListener): Boolean = pauseListeners.remove(listener)

    /** Invalidates every sequence token still held by callers. */
    fun cancelAllGestures() {
        sequencer.cancelAll()
    }

    /**
     * Dispatches [plan] as one gesture and reports completion only while its
     * token is still current, so a pause or mode change makes stale callbacks
     * silent. [onFinished] may be invoked on the main thread.
     */
    fun dispatchPlan(plan: GesturePlan, onFinished: ((Boolean) -> Unit)? = null) {
        if (paused) {
            LogBuffer.d(TAG, "dispatch skipped: paused")
            onFinished?.invoke(false)
            return
        }
        val token = sequencer.beginSequence()
        val gesture = buildGesture(plan)
        if (gesture == null) {
            LogBuffer.w(TAG, "dispatch skipped: invalid gesture plan")
            onFinished?.invoke(false)
            return
        }
        mainHandler.post {
            if (!sequencer.isActive(token) || paused) {
                onFinished?.invoke(false)
                return@post
            }
            val accepted = dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription) {
                    if (!sequencer.isActive(token)) return
                    onFinished?.invoke(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription) {
                    if (!sequencer.isActive(token)) return
                    LogBuffer.w(TAG, "gesture cancelled by system")
                    onFinished?.invoke(false)
                }
            }, mainHandler)
            if (!accepted) {
                LogBuffer.w(TAG, "dispatchGesture rejected")
                onFinished?.invoke(false)
                return@post
            }

            val target = plan.strokes.lastOrNull()?.points?.lastOrNull()
            if (target != null) {
                val px = target.x.toInt()
                val py = target.y.toInt()
                val label = plan.label ?: "UNKNOWN"
                LogBuffer.i(TAG, "TOUCH_OK ($px,$py) -> $label")
                flashDebugDot(target.x, target.y, label)
            }
        }
    }

    /**
     * Flashes a small non-touchable debug dot at [x]/[y] for [durationMs] so a
     * live run shows that the AI really tapped the calibrated button. The dot is
     * a visual-only overlay window (R2) and never intercepts the game's touch.
     */
    private fun flashDebugDot(x: Float, y: Float, label: String, durationMs: Long = 300L) {
        val context = this
        val density = context.resources.displayMetrics.density
        val sizePx = (48 * density).toInt().coerceAtLeast(24)
        val dot = FrameLayout(context).apply { setBackgroundColor(0xFF00E676.toInt()) }
        val control = com.cricketai.brain.overlay.OverlayManager.attachControl(
            context,
            com.cricketai.brain.overlay.WindowRole.DEBUG_DOT,
            sizePx,
            sizePx,
            dot,
            focusable = false,
            touchable = false
        )
        if (control == null) {
            LogBuffer.w(TAG, "TOUCH dot not attached: overlay permission missing")
            return
        }
        control.updatePosition(
            ((x - sizePx / 2f).toInt()).coerceAtLeast(0),
            ((y - sizePx / 2f).toInt()).coerceAtLeast(0)
        )
        val animator = ObjectAnimator.ofFloat(dot, "alpha", 0.7f, 0f).setDuration(durationMs)
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                com.cricketai.brain.overlay.OverlayManager.detachControl(com.cricketai.brain.overlay.WindowRole.DEBUG_DOT)
            }
        })
        animator.start()
    }

    /** Convenience tap used by the REC pad and later by AgentLoop. */
    fun tap(x: Float, y: Float, durationMs: Long = 50L, onFinished: ((Boolean) -> Unit)? = null) {
        val stroke = GestureStroke(listOf(GesturePoint(x, y)), 0L, durationMs)
        dispatchPlan(GesturePlan(listOf(stroke)), onFinished)
    }

    private fun buildGesture(plan: GesturePlan): GestureDescription? {
        if (plan.strokes.isEmpty()) return null
        val builder = GestureDescription.Builder()
        for (stroke in plan.strokes) {
            if (stroke.points.isEmpty() || stroke.durationMs <= 0L || stroke.startTimeMs < 0L) return null
            val path = Path()
            val first = stroke.points.first()
            path.moveTo(first.x, first.y)
            for (index in 1 until stroke.points.size) {
                val point = stroke.points[index]
                path.lineTo(point.x, point.y)
            }
            builder.addStroke(
                GestureDescription.StrokeDescription(path, stroke.startTimeMs, stroke.durationMs)
            )
        }
        return try {
            builder.build()
        } catch (t: IllegalArgumentException) {
            LogBuffer.e(TAG, "invalid gesture plan", t)
            null
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        agentLoop?.release()
        agentLoop = null
        sequencer.cancelAll()
        pauseListeners.clear()
        paused = false
        com.cricketai.brain.overlay.BubbleController.dismiss()
        com.cricketai.brain.overlay.OverlayManager.detachAll()
        if (instance === this) instance = null
        AppState.shared.reset()
        LogBuffer.i(TAG, "Accessibility service destroyed and overlays detached")
    }

    companion object {
        private const val TAG = "HumanTouchA11y"

        @Volatile
        var instance: HumanTouchAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null
    }
}
