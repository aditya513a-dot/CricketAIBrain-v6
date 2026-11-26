package com.cricketai.brain.overlay

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.TextView
import com.cricketai.brain.brain.TrainingLog
import com.cricketai.brain.core.LogBuffer
import com.cricketai.brain.vision.CalibrationData
import com.cricketai.brain.vision.CalRect

/**
 * RecPadController: manages the 5 small touchable REC-mode control windows (R3).
 *   - AIM_PAD: exactly the calibrated aimRegion rect
 *   - BUTTON_A (shot 2 defend), BUTTON_B (shot 3 straight), BUTTON_X (shot 4 off), BUTTON_Y (shot 5 leg)
 * Each is a separate bounded ControlWindow; touches outside reach the game.
 * No full-screen overlay — strict R3 compliance.
 */
class RecPadController(
    private val context: Context,
    private val trainingLog: TrainingLog
) {

    private val TAG = "RecPadController"

    // The five control windows (created on attach, removed on detach)
    private var aimPadWindow: ControlWindow? = null
    private var buttonAWindow: ControlWindow? = null
    private var buttonBWindow: ControlWindow? = null
    private var buttonXWindow: ControlWindow? = null
    private var buttonYWindow: ControlWindow? = null

    // Calibration data for bounds
    private var calibrationData: CalibrationData? = null

    // Touch listeners for each button
    private val aimTouchListener = View.OnTouchListener { v, event ->
        handleTouch(v, event, shotCode = -1) // AIM pad doesn't log a shot, just visual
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
     * Attaches all 5 REC control windows using the calibrated regions.
     * Call when entering REC mode.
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
        // Position: left side, above bottom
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

        LogBuffer.i(TAG, "Attached 5 REC control windows (R3 compliant)")
    }

    /** Detaches all 5 REC control windows. Call when exiting REC mode. */
    fun detach() {
        OverlayManager.detachControl(WindowRole.AIM_PAD)
        OverlayManager.detachControl(WindowRole.BUTTON_A)
        OverlayManager.detachControl(WindowRole.BUTTON_B)
        OverlayManager.detachControl(WindowRole.BUTTON_X)
        OverlayManager.detachControl(WindowRole.BUTTON_Y)

        aimPadWindow = null
        buttonAWindow = null
        buttonBWindow = null
        buttonXWindow = null
        buttonYWindow = null
        calibrationData = null

        LogBuffer.i(TAG, "Detached all REC control windows")
    }

    /** Returns true if REC windows are currently attached. */
    fun isAttached(): Boolean = aimPadWindow?.isAttached() == true

    // ──────────────────────────────────────────────────────────────────
    // Touch handling + training log

    private fun handleTouch(view: View, event: MotionEvent, shotCode: Int) {
        if (event.action != MotionEvent.ACTION_DOWN && event.action != MotionEvent.ACTION_UP) {
            return
        }
        if (event.action == MotionEvent.ACTION_UP) {
            // Log the shot on release (ACTION_UP)
            if (shotCode >= 2) {
                logTrainingSample(view, shotCode, event)
            }
        }
    }

    private fun logTrainingSample(view: View, shotCode: Int, event: MotionEvent) {
        val cal = calibrationData ?: return
        // Screen coordinates of the touch
        val x = (view.getX() + event.getX()).toInt()
        val y = (view.getY() + event.getY()).toInt()

        // Meter info (placeholder — real meter reading comes from VisionEngine)
        val meter = TrainingLog.MeterInfo(
            color = Color.GREEN, // 0xFF00FF00
            position = 0.5f      // normalized 0..1
        )

        // State vector (16 features) — placeholder zeros for now
        // Real FeatureExtractor will fill this during REC
        val state = FloatArray(16)

        val sessionId = trainingLog.currentSessionId ?: "unknown"
        val sample = TrainingLog.TrainingSample(
            ts = System.currentTimeMillis(),
            shot = shotCode,
            x = x,
            y = y,
            meter = meter,
            state = state,
            sessionId = sessionId
        )
        trainingLog.logSample(sample)
    }

    // ──────────────────────────────────────────────────────────────────
    // View factories

    private fun createAimPadView(rect: CalRect): View {
        val view = FrameLayout(context)
        view.layoutParams = ViewGroup.LayoutParams(
            rect.right - rect.left,
            rect.bottom - rect.top
        )
        // Semi-transparent border to visualize the AIM region
        view.setBackgroundResource(android.R.color.transparent)
        // Add a simple border drawable programmatically
        view.setOnTouchListener(aimTouchListener)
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
        // Round corners (API 21+)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            btn.outlineProvider = ViewOutlineProvider.BACKGROUND
            try {
                btn.isClipToOutline = true
            } catch (e: Exception) {
                // Ignore if not available on this API level
            }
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