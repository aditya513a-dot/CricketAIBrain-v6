package com.cricketai.brain.overlay

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.cricketai.brain.core.AppState
import com.cricketai.brain.core.LogBuffer
import com.cricketai.brain.core.Prefs
import com.cricketai.brain.vision.CalibrationData
import com.cricketai.brain.vision.CalRect

/**
 * CalibrateSession: pure Kotlin state machine for calibration steps (AIM -> SCORE_REGION -> WICKET_REGION).
 * Fully testable in JVM unit tests without Android UI dependencies.
 */
class CalibrateSession(
    private val screenWidth: Int = 1080,
    private val screenHeight: Int = 2400
) {
    enum class Step {
        AIM_REGION,
        SCORE_REGION,
        WICKET_REGION,
        COMPLETED
    }

    var currentStep: Step = Step.AIM_REGION
        private set

private var aimRect: CalRect = CalibrationData.DEFAULT.aimRegion
     private var scoreRect: CalRect = CalibrationData.DEFAULT.scoreRegion
     private var wicketRect: CalRect = CalibrationData.DEFAULT.wicketRegion

    // Temporary tap tracker for two-point box definition (top-left and bottom-right taps)
    private var firstTapX: Int = -1
    private var firstTapY: Int = -1

    /** @return true if calibration is finished */
    fun onTouchEvent(x: Int, y: Int): Boolean {
        if (currentStep == Step.COMPLETED) return true

        if (firstTapX < 0) {
            firstTapX = x
            firstTapY = y
            return false // waiting for second tap to define box
        } else {
            val left = Math.min(firstTapX, x)
            val top = Math.min(firstTapY, y)
            val right = Math.max(firstTapX, x)
            val bottom = Math.max(firstTapY, y)
            val rect = CalRect(left, top, Math.max(right, left + 10), Math.max(bottom, top + 10))

            applyRectForCurrentStep(rect)
            firstTapX = -1
            firstTapY = -1
            advanceStep()
            return currentStep == Step.COMPLETED
        }
    }

    fun skipCurrentStep() {
        firstTapX = -1
        firstTapY = -1
        advanceStep()
    }

    private fun applyRectForCurrentStep(rect: CalRect) {
        when (currentStep) {
            Step.AIM_REGION -> aimRect = rect
            Step.SCORE_REGION -> scoreRect = rect
            Step.WICKET_REGION -> wicketRect = rect
            Step.COMPLETED -> {}
        }
    }

    private fun advanceStep() {
        currentStep = when (currentStep) {
            Step.AIM_REGION -> Step.SCORE_REGION
            Step.SCORE_REGION -> Step.WICKET_REGION
            Step.WICKET_REGION -> Step.COMPLETED
            Step.COMPLETED -> Step.COMPLETED
        }
    }

    fun getResultData(): CalibrationData {
        return CalibrationData(
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            aimRegion = aimRect,
            scoreRegion = scoreRect,
            wicketRegion = wicketRect
        )
    }

    fun reset() {
        currentStep = Step.AIM_REGION
        firstTapX = -1
        firstTapY = -1
        aimRect = CalibrationData.DEFAULT.aimRegion
        scoreRect = CalibrationData.DEFAULT.scoreRegion
        wicketRect = CalibrationData.DEFAULT.wicketRegion
    }
}

/**
 * CalibrateController: manages the full-screen touchable calibration screen.
 * Strictly enforces Hard Rule R1: Only one full-screen touchable window may ever exist:
 * the CAL calibration screen, and only during CAL mode. When CAL ends, the window is removed.
 */
object CalibrateController {

    private const val TAG = "CalibrateController"
    @Volatile
    private var calWindow: ControlWindow? = null
    @Volatile
    private var session: CalibrateSession? = null

    private val appState = AppState()

    @Synchronized
    fun start(context: Context) {
        if (calWindow != null && calWindow!!.isAttached()) return

        // Transition AppState to CALIBRATING
        if (!appState.transitionTo(AppState.State.CALIBRATING)) {
            LogBuffer.w(TAG, "Cannot start CAL: state transition rejected")
            return
        }

        val appContext = context.applicationContext ?: context
        val metrics = appContext.resources.displayMetrics
        val screenWidth = metrics.widthPixels.coerceAtLeast(1080)
        val screenHeight = metrics.heightPixels.coerceAtLeast(2400)

        val calSession = CalibrateSession(screenWidth, screenHeight)
        session = calSession

        val container = FrameLayout(appContext).apply {
            setBackgroundColor(Color.parseColor("#80000000")) // semi-transparent overlay
        }

        val infoLayout = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(32, 64, 32, 32)
        }

        val titleText = TextView(appContext).apply {
            text = "CricketAI Calibration (R1 Mode)"
            setTextColor(Color.WHITE)
            textSize = 18f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        infoLayout.addView(titleText)

        val stepText = TextView(appContext).apply {
            text = "Tap Top-Left & Bottom-Right for: AIM Region"
            setTextColor(Color.YELLOW)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 32)
        }
        infoLayout.addView(stepText)

        val btnLayout = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val skipBtn = Button(appContext).apply {
            text = "SKIP POINT"
            setOnClickListener {
                calSession.skipCurrentStep()
                updateInstructionText(stepText, calSession)
                if (calSession.currentStep == CalibrateSession.Step.COMPLETED) {
                    finishCalibration(appContext, calSession)
                }
            }
        }

        val cancelBtn = Button(appContext).apply {
            text = "Cancel"
            setOnClickListener {
                cancel()
            }
        }

        btnLayout.addView(skipBtn)
        btnLayout.addView(cancelBtn)
        infoLayout.addView(btnLayout)

        val containerParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = 100
        }
        container.addView(infoLayout, containerParams)

        container.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                val finished = calSession.onTouchEvent(event.rawX.toInt(), event.rawY.toInt())
                updateInstructionText(stepText, calSession)
                if (finished) {
                    finishCalibration(appContext, calSession)
                }
            }
            true
        }

        // R1: Attach calibration screen exclusively in CALIBRATING mode
        val control = OverlayManager.attachCalibrationScreen(appContext, screenWidth, screenHeight, container)
        if (control != null) {
            calWindow = control
            LogBuffer.i(TAG, "CalibrateController started successfully (R1 strict compliance)")
        } else {
            appState.reset()
            LogBuffer.e(TAG, "Failed to attach CAL screen window")
        }
    }

    private fun updateInstructionText(textView: TextView, session: CalibrateSession) {
        val label = when (session.currentStep) {
            CalibrateSession.Step.AIM_REGION -> "Tap Top-Left & Bottom-Right for: AIM Region"
            CalibrateSession.Step.SCORE_REGION -> "Tap Top-Left & Bottom-Right for: SCORE_REGION"
            CalibrateSession.Step.WICKET_REGION -> "Tap Top-Left & Bottom-Right for: Wicket Region"
            CalibrateSession.Step.COMPLETED -> "Calibration Completed!"
        }
        textView.text = label
    }

    @Synchronized
    fun finishCalibration(context: Context, session: CalibrateSession) {
        val data = session.getResultData()
        saveCalibration(context, data)
        detach()
        appState.reset()
        LogBuffer.i(TAG, "Calibration finished and saved successfully")
    }

    @Synchronized
    fun cancel() {
        detach()
        appState.reset()
        LogBuffer.i(TAG, "Calibration cancelled and state reset to IDLE")
    }

    @Synchronized
    private fun detach() {
        OverlayManager.detachCalibrationScreen()
        calWindow = null
        session = null
    }

    private fun saveCalibration(context: Context, data: CalibrationData) {
        val prefs = Prefs.fromContext(context)
        prefs.putInt("cal_aim_l", data.aimRegion.left)
        prefs.putInt("cal_aim_t", data.aimRegion.top)
        prefs.putInt("cal_aim_r", data.aimRegion.right)
        prefs.putInt("cal_aim_b", data.aimRegion.bottom)

        prefs.putInt("cal_score_l", data.scoreRegion.left)
        prefs.putInt("cal_score_t", data.scoreRegion.top)
        prefs.putInt("cal_score_r", data.scoreRegion.right)
        prefs.putInt("cal_score_b", data.scoreRegion.bottom)

        prefs.putInt("cal_wicket_l", data.wicketRegion.left)
        prefs.putInt("cal_wicket_t", data.wicketRegion.top)
        prefs.putInt("cal_wicket_r", data.wicketRegion.right)
        prefs.putInt("cal_wicket_b", data.wicketRegion.bottom)
    }

    @Synchronized
    fun isCalibrating(): Boolean = calWindow?.isAttached() == true
}
