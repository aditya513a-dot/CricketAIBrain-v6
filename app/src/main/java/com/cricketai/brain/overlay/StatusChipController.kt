package com.cricketai.brain.overlay

import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.TextView
import com.cricketai.brain.agent.GameState
import com.cricketai.brain.core.AppState
import com.cricketai.brain.core.LogBuffer
import com.cricketai.brain.core.Prefs

/**
 * Small status chip shown during PLAY/REC (Overlay window map).
 *
 * It is its own bounded window (R3) and is created with FLAG_NOT_TOUCHABLE, so
 * it can never steal a touch from the game. Updates are marshalled to the main
 * thread because the agent thread reports new scores.
 */
object StatusChipController {

    private const val TAG = "StatusChipController"

    @Volatile
    private var control: ControlWindow? = null

    @Volatile
    private var textView: TextView? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    @Synchronized
    fun show(context: Context) {
        if (control?.isAttached() == true) {
            update(context, AppState.shared.current())
            return
        }
        val appContext = context.applicationContext ?: context
        val density = appContext.resources.displayMetrics.density
        val widthPx = (236 * density).toInt()
        val heightPx = (40 * density).toInt()

        val view = TextView(appContext).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER_VERTICAL
            setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
            setBackgroundColor(Color.parseColor("#CC101820"))
            text = StatusChipModel.format(AppState.shared.current(), snapshotFromPrefs(appContext))
        }
        textView = view

        val attached = OverlayManager.attachControl(
            appContext,
            WindowRole.STATUS_CHIP,
            widthPx,
            heightPx,
            view,
            focusable = false,
            // Visual only: never intercept a touch.
            touchable = false
        )
        control = attached
        if (attached == null) {
            textView = null
            LogBuffer.w(TAG, "Status chip could not be attached")
            return
        }
        attached.updatePosition((16 * density).toInt(), (64 * density).toInt())
        LogBuffer.i(TAG, "Status chip shown (R2/R3 compliant, not touchable)")
    }

    /** Redraws for [state] using the persisted match numbers. */
    fun update(context: Context, state: AppState.State) {
        val snapshot = snapshotFromPrefs(context.applicationContext ?: context)
        update(state, snapshot)
    }

    fun update(state: AppState.State, snapshot: GameState.Snapshot) {
        val text = StatusChipModel.format(state, snapshot)
        mainHandler.post {
            textView?.text = text
        }
    }

    /** Called from the agent thread after a confirmed ball. */
    fun refresh(context: Context, state: AppState.State) {
        update(context, state)
    }

    @Synchronized
    fun dismiss() {
        OverlayManager.detachControl(WindowRole.STATUS_CHIP)
        control = null
        textView = null
        LogBuffer.i(TAG, "Status chip dismissed")
    }

    @Synchronized
    fun isVisible(): Boolean = control?.isAttached() == true

    /** Reads the numbers [com.cricketai.brain.agent.GameState] persists for the agent. */
    private fun snapshotFromPrefs(context: Context): GameState.Snapshot {
        val prefs = Prefs.fromContext(context)
        val overs = prefs.getInt(Prefs.KEY_OVERS, 0).coerceAtLeast(0)
        return GameState.Snapshot(
            score = prefs.getInt(Prefs.KEY_RUNS, 0).coerceAtLeast(0),
            wickets = prefs.getInt(Prefs.KEY_WICKETS, 0).coerceAtLeast(0),
            balls = overs * GameState.BALLS_PER_OVER,
            lastSix = emptyList(),
            ballsSinceWicket = 0
        )
    }
}
