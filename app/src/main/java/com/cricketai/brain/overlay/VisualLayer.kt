package com.cricketai.brain.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.cricketai.brain.core.LogBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * VisualLayer: full-screen overlay view that renders REC pad graphics, crosshair, and status.
 * Strictly enforces Hard Rule R2: FLAG_NOT_TOUCHABLE is permanently set and never toggled.
 */
class VisualLayer(context: Context, screenWidth: Int, screenHeight: Int) : View(context) {

    private val TAG = "VisualLayer"
    private val attached = AtomicBoolean(false)
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val spec = OverlayWindowSpec.visualLayer(screenWidth, screenHeight)

    val layoutParams: WindowManager.LayoutParams = WindowManager.LayoutParams(
        spec.width,
        spec.height,
        spec.type,
        spec.flags, // Guaranteed FLAG_NOT_TOUCHABLE via OverlayWindowSpec.visualLayer()
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = 0
        y = 0
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = spec.cutoutMode
        }
    }

    init {
        // R2 safety check
        require((layoutParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) {
            "Hard Rule R2 Violation: VisualLayer must never be touchable"
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Lightweight drawing hooks for crosshair / status indicators can be added here
    }

    fun attach() {
        if (attached.compareAndSet(false, true)) {
            try {
                windowManager.addView(this, layoutParams)
                LogBuffer.i(TAG, "Attached VisualLayer (${spec.width}x${spec.height}), FLAG_NOT_TOUCHABLE enforced")
            } catch (e: Exception) {
                attached.set(false)
                LogBuffer.e(TAG, "Failed to attach VisualLayer", e)
            }
        }
    }

    fun detach() {
        if (attached.compareAndSet(true, false)) {
            try {
                windowManager.removeView(this)
                LogBuffer.i(TAG, "Detached VisualLayer")
            } catch (e: Exception) {
                LogBuffer.e(TAG, "Failed to detach VisualLayer", e)
            }
        }
    }

    fun isAttached(): Boolean = attached.get()
}
