package com.cricketai.brain.overlay

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.cricketai.brain.agent.FrameBus
import com.cricketai.brain.agent.GameFrame
import com.cricketai.brain.agent.GameState
import com.cricketai.brain.agent.ManualReward
import com.cricketai.brain.agent.MeterTiming
import com.cricketai.brain.agent.RecSampler
import com.cricketai.brain.agent.RewardPadModel
import com.cricketai.brain.brain.FeatureExtractor
import com.cricketai.brain.brain.TrainingLog
import com.cricketai.brain.core.LogBuffer
import com.cricketai.brain.vision.CalibrationData
import com.cricketai.brain.vision.CalRect

/**
 * RecPadController: manages the 6 small touchable REC-mode control windows (R3).
 *   - AIM_PAD: exactly the calibrated aimRegion rect
 *   - BUTTON_A (shot 2 defend), BUTTON_B (shot 3 straight), BUTTON_X (shot 4 off), BUTTON_Y (shot 5 leg)
 *   - REWARD_PAD: runs/wicket labels for the shot that was just recorded (Step 8d)
 * Each is a separate bounded ControlWindow; touches outside reach the game.
 * No full-screen overlay — strict R3 compliance.
 *
 * Flow: owner taps a shot button -> a real FeatureExtractor sample is written to
 * TrainingLog and the reward pad arms that shot -> owner taps 0/1/2/3/4/6 or W ->
 * a FeedbackSample is written. A result tap without an armed shot is ignored.
 */
class RecPadController(
    private val context: Context,
    private val trainingLog: TrainingLog,
    private val sampler: RecSampler = RecSampler(),
    private val frameProvider: () -> GameFrame? = { FrameBus.latest() },
    private val snapshotProvider: () -> GameState.Snapshot = { RecSampler.EMPTY_SNAPSHOT },
    private val onFeedback: ((ManualReward) -> Unit)? = null
) {

    private val TAG = "RecPadController"

    // The five shot-control windows (created on attach, removed on detach)
    private var aimPadWindow: ControlWindow? = null
    private var buttonAWindow: ControlWindow? = null
    private var buttonBWindow: ControlWindow? = null
    private var buttonXWindow: ControlWindow? = null
    private var buttonYWindow: ControlWindow? = null

    // Step 8d: manual result pad
    private var rewardPadWindow: ControlWindow? = null
    private var rewardStatus: TextView? = null
    private val rewardPad = RewardPadModel()

    // Calibration data for bounds
    private var calibrationData: CalibrationData? = null

    private val aimTouchListener = View.OnTouchListener { v, event ->
        handleTouch(v, event, shotCode = -1) // AIM pad is visual only; no sample
        true
    }

    private val buttonATouchListener = View.OnTouchListener { v, event ->
        handleTouch(v, event, shotCode = 2) // defend
        true
    }

    private val buttonBTouchListener = View.OnTouchListener { v, event ->
        handleTouch(v, event, shotCode = 3) // straight
        true
    }

    private val buttonXTouchListener = View.OnTouchListener { v, event ->
        handleTouch(v, event, shotCode = 4) // off
        true
    }

    private val buttonYTouchListener = View.OnTouchListener { v, event ->
        handleTouch(v, event, shotCode = 5) // leg
        true
    }

    /**
     * Attaches the REC controls using the calibrated regions.
     * Call when entering REC mode, after [TrainingLog.startSession].
     */
    fun attach(calibrationData: CalibrationData) {
        if (this.calibrationData != null) {
            LogBuffer.w(TAG, "Already attached, call detach() first")
            return
        }
        this.calibrationData = calibrationData

        // 1) AIM_PAD — exactly the aimRegion bounds
        val aimRect = calibrationData.aimRegion
        val aimView = createAimPadView(aimRect)
        aimPadWindow = OverlayManager.attachControl(
            context,
            WindowRole.AIM_PAD,
            aimRect.right - aimRect.left,
            aimRect.bottom - aimRect.top,
            aimView,
            focusable = false
        )
        aimPadWindow?.updatePosition(aimRect.left, aimRect.top)
        aimView.setOnTouchListener(aimTouchListener)

        // 2) BUTTON_A (defend) — bottom-left area
        val buttonSize = dpToPx(72)
        val btnAView = createShotButtonView("A", 2, Color.parseColor("#4CAF50"))
        buttonAWindow = OverlayManager.attachControl(
            context,
            WindowRole.BUTTON_A,
            buttonSize,
            buttonSize,
            btnAView,
            focusable = false
        )
        val aX = dpToPx(16)
        val aY = calibrationData.screenHeight - buttonSize - dpToPx(16)
        buttonAWindow?.updatePosition(aX, aY)
        btnAView.setOnTouchListener(buttonATouchListener)

        // 3) BUTTON_B (straight) — bottom-center-left
        val btnBView = createShotButtonView("B", 3, Color.parseColor("#2196F3"))
        buttonBWindow = OverlayManager.attachControl(
            context,
            WindowRole.BUTTON_B,
            buttonSize,
            buttonSize,
            btnBView,
            focusable = false
        )
        val bX = dpToPx(16) + buttonSize + dpToPx(12)
        val bY = calibrationData.screenHeight - buttonSize - dpToPx(16)
        buttonBWindow?.updatePosition(bX, bY)
        btnBView.setOnTouchListener(buttonBTouchListener)

        // 4) BUTTON_X (off) — bottom-center-right
        val btnXView = createShotButtonView("X", 4, Color.parseColor("#FF9800"))
        buttonXWindow = OverlayManager.attachControl(
            context,
            WindowRole.BUTTON_X,
            buttonSize,
            buttonSize,
            btnXView,
            focusable = false
        )
        val xX = dpToPx(16) + 2 * (buttonSize + dpToPx(12))
        val xY = calibrationData.screenHeight - buttonSize - dpToPx(16)
        buttonXWindow?.updatePosition(xX, xY)
        btnXView.setOnTouchListener(buttonXTouchListener)

        // 5) BUTTON_Y (leg) — bottom-right
        val btnYView = createShotButtonView("Y", 5, Color.parseColor("#F44336"))
        buttonYWindow = OverlayManager.attachControl(
            context,
            WindowRole.BUTTON_Y,
            buttonSize,
            buttonSize,
            btnYView,
            focusable = false
        )
        val yX = dpToPx(16) + 3 * (buttonSize + dpToPx(12))
        val yY = calibrationData.screenHeight - buttonSize - dpToPx(16)
        buttonYWindow?.updatePosition(yX, yY)
        btnYView.setOnTouchListener(buttonYTouchListener)

        // 6) REWARD_PAD (Step 8d) — bounded strip under the calibrated score region
        attachRewardPad(calibrationData)

        LogBuffer.i(TAG, "Attached 6 REC control windows (R3 compliant)")
    }

    /** Detaches every REC control window. Call when exiting REC mode. */
    fun detach() {
        OverlayManager.detachControl(WindowRole.AIM_PAD)
        OverlayManager.detachControl(WindowRole.BUTTON_A)
        OverlayManager.detachControl(WindowRole.BUTTON_B)
        OverlayManager.detachControl(WindowRole.BUTTON_X)
        OverlayManager.detachControl(WindowRole.BUTTON_Y)
        OverlayManager.detachControl(WindowRole.REWARD_PAD)

        aimPadWindow = null
        buttonAWindow = null
        buttonBWindow = null
        buttonXWindow = null
        buttonYWindow = null
        rewardPadWindow = null
        rewardStatus = null
        rewardPad.reset()
        sampler.reset()
        calibrationData = null

        LogBuffer.i(TAG, "Detached all REC control windows")
    }

    /** Returns true if REC windows are currently attached. */
    fun isAttached(): Boolean =
        aimPadWindow?.isAttached() == true || rewardPadWindow?.isAttached() == true

    /** True while a shot is waiting for its manual result. */
    fun isRewardArmed(): Boolean = rewardPad.isArmed()

    // ──────────────────────────────────────────────────────────────────
    // Touch handling + training log

    private fun handleTouch(view: View, event: MotionEvent, shotCode: Int) {
        if (event.action != MotionEvent.ACTION_UP) return
        if (shotCode < 2) return
        logTrainingSample(view, shotCode, event)
    }

    private fun logTrainingSample(view: View, shotCode: Int, event: MotionEvent) {
        val cal = calibrationData ?: return
        val x = (view.getX() + event.getX()).toInt()
        val y = (view.getY() + event.getY()).toInt()
        val sessionId = trainingLog.currentSessionId ?: "unknown"

        val sample = sampler.sample(
            shot = shotCode,
            x = x,
            y = y,
            frame = frameProvider(),
            calibration = cal,
            snapshot = snapshotProvider(),
            sessionId = sessionId
        )
        if (sample == null) {
            LogBuffer.w(TAG, "Ignored touch for invalid shot $shotCode")
            return
        }
        trainingLog.logSample(sample)

        val timing = MeterTiming.errorMs(sample.state[FeatureExtractor.F_METER_POSITION])
        rewardPad.arm(shotCode, timing, x, y, sessionId)
        setRewardStatus("${shotLabel(shotCode)} armed -> tap result")
    }

    private fun submitReward(runs: Int, wicket: Boolean) {
        val reward = rewardPad.submit(runs, wicket)
        if (reward == null) {
            setRewardStatus("No shot armed - tap A/B/X/Y first")
            LogBuffer.w(TAG, "Manual result ignored: no shot armed")
            return
        }
        val sessionId = reward.sessionId ?: trainingLog.currentSessionId ?: "unknown"
        trainingLog.logFeedback(
            TrainingLog.FeedbackSample(
                ts = System.currentTimeMillis(),
                shot = reward.shot,
                runs = reward.runs,
                wicket = reward.wicket,
                timingErrorMs = reward.timingErrorMs,
                x = reward.x,
                y = reward.y,
                sessionId = sessionId
            )
        )
        onFeedback?.invoke(reward)
        setRewardStatus("${shotLabel(reward.shot)} -> ${reward.label}")
        LogBuffer.i(TAG, "Manual feedback: shot=${reward.shot} runs=${reward.runs} wicket=${reward.wicket}")
    }

    private fun skipReward() {
        val hadPending = rewardPad.skip()
        setRewardStatus(if (hadPending) "Skipped" else "Nothing to skip")
    }

    private fun setRewardStatus(text: String) {
        rewardStatus?.text = text
    }

    private fun shotLabel(shot: Int): String = when (shot) {
        2 -> "A"
        3 -> "B"
        4 -> "X"
        5 -> "Y"
        else -> shot.toString()
    }

    // ──────────────────────────────────────────────────────────────────
    // View factories

    private fun attachRewardPad(cal: CalibrationData) {
        val density = context.resources.displayMetrics.density
        val widthPx = minOf((360 * density).toInt(), cal.screenWidth - dpToPx(32))
            .coerceAtLeast((240 * density).toInt())
        val heightPx = (108 * density).toInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#DD101820"))
            setPadding(dpToPx(8), dpToPx(6), dpToPx(8), dpToPx(6))
        }

        val status = TextView(context).apply {
            text = "REC: tap a shot, then the result"
            setTextColor(Color.WHITE)
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dpToPx(4))
        }
        rewardStatus = status
        container.addView(
            status,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val runsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        for (runs in intArrayOf(0, 1, 2, 3, 4, 6)) {
            addPadButton(runsRow, runs.toString(), Color.parseColor("#37474F")) {
                submitReward(runs, wicket = false)
            }
        }
        container.addView(
            runsRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpToPx(34)
            )
        )

        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dpToPx(4), 0, 0)
        }
        addPadButton(actionRow, "WICKET", Color.parseColor("#C62828")) {
            submitReward(0, wicket = true)
        }
        addPadButton(actionRow, "SKIP", Color.parseColor("#546E7A")) {
            skipReward()
        }
        container.addView(
            actionRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpToPx(34)
            )
        )

        val control = OverlayManager.attachControl(
            context,
            WindowRole.REWARD_PAD,
            widthPx,
            heightPx,
            container,
            focusable = false
        )
        rewardPadWindow = control
        val x = ((cal.screenWidth - widthPx) / 2).coerceAtLeast(0)
        val y = if (cal.scoreRegion.bottom > 0) {
            (cal.scoreRegion.bottom + dpToPx(12)).coerceAtMost(cal.screenHeight - heightPx)
        } else {
            dpToPx(16)
        }
        control?.updatePosition(x, y)
        LogBuffer.i(TAG, "Reward pad attached (R3 bounded ${widthPx}x$heightPx)")
    }

    private fun addPadButton(row: LinearLayout, label: String, color: Int, onClick: () -> Unit) {
        val button = Button(context).apply {
            text = label
            textSize = 11f
            setTextColor(Color.WHITE)
            setBackgroundColor(color)
            minHeight = 0
            minWidth = 0
            setPadding(0, 0, 0, 0)
            setOnClickListener { onClick() }
        }
        val params = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            .apply { setMargins(dpToPx(2), 0, dpToPx(2), 0) }
        row.addView(button, params)
    }

    private fun createAimPadView(rect: CalRect): View {
        val view = FrameLayout(context)
        view.layoutParams = ViewGroup.LayoutParams(
            rect.right - rect.left,
            rect.bottom - rect.top
        )
        view.setBackgroundResource(android.R.color.transparent)
        return view
    }

    private fun createShotButtonView(label: String, shotCode: Int, color: Int): View {
        val btn = TextView(context)
        btn.text = label
        btn.textSize = 24f
        btn.setTextColor(Color.WHITE)
        btn.gravity = Gravity.CENTER
        btn.setBackgroundColor(color)
        btn.setPadding(dpToPx(8), dpToPx(8), dpToPx(8), dpToPx(8))
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            btn.outlineProvider = ViewOutlineProvider.BACKGROUND
        }
        btn.tag = shotCode
        return btn
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * context.resources.displayMetrics.density).toInt()
    }

    // Expose current session id for testing/debugging
    val currentSessionId: String?
        get() = trainingLog.currentSessionId
}
