package com.cricketai.brain.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.cricketai.brain.core.LogBuffer

/**
 * BubbleController: manages a 64x64 dp draggable floating bubble (R3 bounded window).
 * Short tap toggles RadialMenuController; dragging updates the window position via ControlWindow.updatePosition.
 */
object BubbleController {

    private const val TAG = "BubbleController"
    @Volatile
    private var controlWindow: ControlWindow? = null
    @Volatile
    private var bubbleView: View? = null

    @Synchronized
    fun show(context: Context) {
        if (controlWindow != null && controlWindow!!.isAttached()) {
            return
        }

        val appContext = context.applicationContext ?: context
        val density = appContext.resources.displayMetrics.density
        val sizePx = (64 * density).toInt()

        val view = FrameLayout(appContext).apply {
            val drawable = GradientDrawable().apply {
                shape = GradientDrawable.ELLIPSE
                setColor(Color.parseColor("#E91E63")) // Pink CricketAI bubble
                setStroke((2 * density).toInt(), Color.WHITE)
            }
            background = drawable
            elevation = 8f

            val label = TextView(appContext).apply {
                text = "🏏"
                textSize = 20f
                setTextColor(Color.WHITE)
                gravity = android.view.Gravity.CENTER
            }
            val params = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            addView(label, params)
        }

        var initialX = 0
        var initialY = 100
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false
        val clickThreshold = 10f

        @SuppressLint("ClickableViewAccessibility")
        view.setOnTouchListener { _, event ->
            val cw = controlWindow ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = cw.layoutParams.x
                    initialY = cw.layoutParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - initialTouchX
                    val dy = event.rawY - initialTouchY
                    if (Math.abs(dx) > clickThreshold || Math.abs(dy) > clickThreshold) {
                        isDragging = true
                    }
                    if (isDragging) {
                        val newX = initialX + dx.toInt()
                        val newY = initialY + dy.toInt()
                        cw.updatePosition(newX, newY)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging) {
                        // Short tap: toggle radial menu
                        RadialMenuController.toggle(appContext)
                    }
                    true
                }
                else -> false
            }
        }

        val control = OverlayManager.attachControl(
            appContext,
            WindowRole.BUBBLE,
            sizePx,
            sizePx,
            view,
            focusable = false
        )
        controlWindow = control
        bubbleView = view
        LogBuffer.i(TAG, "BubbleController shown")
    }

    @Synchronized
    fun dismiss() {
        RadialMenuController.dismiss()
        OverlayManager.detachControl(WindowRole.BUBBLE)
        controlWindow = null
        bubbleView = null
        LogBuffer.i(TAG, "BubbleController dismissed")
    }

    @Synchronized
    fun isVisible(): Boolean = controlWindow?.isAttached() == true
}
