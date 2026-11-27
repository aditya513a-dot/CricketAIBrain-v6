package com.cricketai.brain.overlay

import android.content.Context
import android.provider.Settings
import com.cricketai.brain.core.LogBuffer
import java.util.concurrent.ConcurrentHashMap

/**
 * OverlayManager: singleton owner of all active overlay windows.
 * Enforces R1 (CAL screen rule), R2 (VisualLayer non-touchable), and R3 (bounded controls).
 * Implements Section 15 rule: every addView has a matching removeView; clean up on mode change / service destroy.
 */
object OverlayManager {

    private const val TAG = "OverlayManager"

    private val controls = ConcurrentHashMap<WindowRole, ControlWindow>()
    @Volatile
    private var visualLayer: VisualLayer? = null
    @Volatile
    private var calScreenWindow: ControlWindow? = null

    @Synchronized
    fun hasOverlayPermission(context: Context): Boolean {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else {
            true
        }
    }

    @Synchronized
    fun attachVisualLayer(context: Context, screenWidth: Int, screenHeight: Int) {
        if (!hasOverlayPermission(context)) {
            LogBuffer.w(TAG, "Cannot attach VisualLayer: Overlay permission missing")
            return
        }
        if (visualLayer == null || !visualLayer!!.isAttached()) {
            val layer = VisualLayer(context, screenWidth, screenHeight)
            layer.attach()
            visualLayer = layer
        }
    }

    @Synchronized
    fun detachVisualLayer() {
        visualLayer?.detach()
        visualLayer = null
    }

    @Synchronized
    fun attachControl(
        context: Context,
        role: WindowRole,
        width: Int,
        height: Int,
        view: android.view.View,
        focusable: Boolean = false,
        touchable: Boolean = true
    ): ControlWindow? {
        if (!hasOverlayPermission(context)) {
            LogBuffer.w(TAG, "Cannot attach control $role: Overlay permission missing")
            return null
        }
        if (role == WindowRole.VISUAL_LAYER || role == WindowRole.CALIBRATION_SCREEN) {
            LogBuffer.e(TAG, "Use dedicated attach methods for full-screen roles like $role")
            return null
        }
        // R3: controls are individual bounded windows
        val existing = controls[role]
        if (existing != null && existing.isAttached()) {
            return existing
        }
        val control = ControlWindow(context, role, width, height, view, focusable, touchable)
        control.attach()
        controls[role] = control
        return control
    }

    @Synchronized
    fun detachControl(role: WindowRole) {
        controls.remove(role)?.detach()
    }

    @Synchronized
    fun attachCalibrationScreen(context: Context, screenWidth: Int, screenHeight: Int, view: android.view.View): ControlWindow? {
        if (!hasOverlayPermission(context)) {
            LogBuffer.w(TAG, "Cannot attach CAL screen: Overlay permission missing")
            return null
        }
        // R1: Only one full-screen touchable window may ever exist: CAL screen, and only during CAL mode.
        detachCalibrationScreen()
        
        val spec = OverlayWindowSpec.calScreen(screenWidth, screenHeight, true)
        val calControl = ControlWindow(context, WindowRole.CALIBRATION_SCREEN, spec.width, spec.height, view, initialFocusable = true)
        calControl.attach()
        calScreenWindow = calControl
        LogBuffer.i(TAG, "Attached CAL calibration screen window (R1 sole full-screen touchable exception)")
        return calControl
    }

    @Synchronized
    fun detachCalibrationScreen() {
        calScreenWindow?.detach()
        calScreenWindow = null
        LogBuffer.i(TAG, "Detached CAL calibration screen window (R1 compliance)")
    }

    @Synchronized
    fun detachAll() {
        LogBuffer.i(TAG, "Detaching all overlay windows (cleanup on service destroy / mode change)")
        detachVisualLayer()
        detachCalibrationScreen()
        for ((role, control) in controls) {
            control.detach()
        }
        controls.clear()
    }

    @Synchronized
    fun getControl(role: WindowRole): ControlWindow? = controls[role]

    @Synchronized
    fun isVisualLayerAttached(): Boolean = visualLayer?.isAttached() == true
}
