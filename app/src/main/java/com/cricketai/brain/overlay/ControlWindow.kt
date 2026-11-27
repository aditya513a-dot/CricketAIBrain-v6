package com.cricketai.brain.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.cricketai.brain.core.LogBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ControlWindow: manages a small interactive overlay control window (Bubble, Radial Menu, AIM pad, A/B/X/Y, Coach Key dialog).
 * Enforces Hard Rule R3: exactly the size of the control; touches outside reach the game.
 */
class ControlWindow(
    private val context: Context,
    val role: WindowRole,
    initialWidth: Int,
    initialHeight: Int,
    private val view: View,
    initialFocusable: Boolean = false,
    initialTouchable: Boolean = true
) {
    private val TAG = "ControlWindow_${role.name}"
    private val attached = AtomicBoolean(false)
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val spec = if (role == WindowRole.CALIBRATION_SCREEN) {
        // R1: the CAL screen is the single full-screen touchable window allowed,
        // and attachCalibrationScreen() only constructs it in CALIBRATING mode.
        OverlayWindowSpec.calScreen(initialWidth, initialHeight, isCalMode = true)
    } else {
        OverlayWindowSpec.controlWindow(
            role,
            initialWidth,
            initialHeight,
            initialFocusable,
            initialTouchable
        )
    }

    val layoutParams: WindowManager.LayoutParams = WindowManager.LayoutParams(
        spec.width,
        spec.height,
        spec.type,
        spec.flags,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = 0
        y = 0
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = spec.cutoutMode
        }
    }

    fun attach() {
        if (attached.compareAndSet(false, true)) {
            try {
                windowManager.addView(view, layoutParams)
                LogBuffer.i(TAG, "Attached control window $role (${spec.width}x${spec.height})")
            } catch (e: Exception) {
                attached.set(false)
                LogBuffer.e(TAG, "Failed to attach control window $role", e)
            }
        }
    }

    fun detach() {
        if (attached.compareAndSet(true, false)) {
            try {
                windowManager.removeView(view)
                LogBuffer.i(TAG, "Detached control window $role")
            } catch (e: Exception) {
                LogBuffer.e(TAG, "Failed to detach control window $role", e)
            }
        }
    }

    fun updatePosition(x: Int, y: Int) {
        if (!attached.get()) return
        layoutParams.x = x
        layoutParams.y = y
        try {
            windowManager.updateViewLayout(view, layoutParams)
        } catch (e: Exception) {
            LogBuffer.e(TAG, "Failed to update position for $role", e)
        }
    }

    fun setFocusable(focusable: Boolean) {
        if (focusable) {
            layoutParams.flags = layoutParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            layoutParams.flags = layoutParams.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (attached.get()) {
            try {
                windowManager.updateViewLayout(view, layoutParams)
            } catch (e: Exception) {
                LogBuffer.e(TAG, "Failed to update focusable flag for $role", e)
            }
        }
    }

    fun isAttached(): Boolean = attached.get()
}
