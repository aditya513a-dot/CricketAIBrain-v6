package com.cricketai.brain.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.cricketai.brain.core.AppState
import com.cricketai.brain.core.LogBuffer
import com.cricketai.brain.core.SecureKeyStore

/**
 * RadialMenuController: manages the bounded menu window (WindowRole.RADIAL_MENU, R3).
 * Provides mode switches and actions: CAL, REC, PLAY/PAUSE, Coach Key, EXIT, plus dismiss.
 * Coach Key opens a dedicated focusable ControlWindow dialog (WindowRole.COACH_KEY_DIALOG) with EncryptedSharedPreferences saving.
 */
object RadialMenuController {

    private const val TAG = "RadialMenuController"
    @Volatile
    private var menuControl: ControlWindow? = null
    @Volatile
    private var dialogControl: ControlWindow? = null

    @Synchronized
    fun toggle(context: Context) {
        if (menuControl != null && menuControl!!.isAttached()) {
            dismiss()
        } else {
            show(context)
        }
    }

    @Synchronized
    fun show(context: Context) {
        if (menuControl != null && menuControl!!.isAttached()) return
        val appContext = context.applicationContext ?: context
        val density = appContext.resources.displayMetrics.density
        val entries = RadialMenuModel.entries(AppState.shared.current())
        val widthPx = (260 * density).toInt()
        val heightPx = ((76 + entries.size * 50) * density).toInt()

        val layout = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#E6212121")) // dark translucent
            setPadding((16 * density).toInt(), (16 * density).toInt(), (16 * density).toInt(), (16 * density).toInt())
            elevation = 12f
        }

        val title = TextView(appContext).apply {
            text = "CricketAI Menu v6.0"
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, (12 * density).toInt())
        }
        layout.addView(title)

        fun addMenuButton(text: String, onClick: () -> Unit) {
            val btn = Button(appContext).apply {
                this.text = text
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#FF3700B3"))
                setOnClickListener { onClick() }
            }
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (42 * density).toInt()
            ).apply {
                setMargins(0, 0, 0, (8 * density).toInt())
            }
            layout.addView(btn, params)
        }

        for (entry in entries) {
            addMenuButton(entry.label) {
                handleAction(entry.action, appContext)
            }
        }

        val control = OverlayManager.attachControl(
            appContext,
            WindowRole.RADIAL_MENU,
            widthPx,
            heightPx,
            layout,
            focusable = true
        )
        menuControl = control
        LogBuffer.i(TAG, "RadialMenu shown")
    }

    @Synchronized
    fun dismiss() {
        OverlayManager.detachControl(WindowRole.RADIAL_MENU)
        menuControl = null
    }

    /** Executes one resolved menu entry; every branch leaves the menu closed. */
    private fun handleAction(action: RadialMenuAction, context: Context) {
        dismiss()
        when (action) {
            RadialMenuAction.CALIBRATE -> {
                LogBuffer.i(TAG, "Menu action: CAL clicked")
                CalibrateController.start(context)
            }

            RadialMenuAction.TOGGLE_REC -> {
                LogBuffer.i(TAG, "Menu action: REC toggle")
                ModeController.toggleRec(context)
            }

            RadialMenuAction.TOGGLE_PLAY -> {
                LogBuffer.i(TAG, "Menu action: PLAY toggle")
                ModeController.togglePlay(context)
            }

            RadialMenuAction.STOP_PLAY -> {
                LogBuffer.i(TAG, "Menu action: STOP PLAY")
                ModeController.stopPlay(context)
            }

            RadialMenuAction.COACH_KEY -> showCoachKeyDialog(context)

            RadialMenuAction.EXIT -> {
                LogBuffer.i(TAG, "Menu action: EXIT clicked")
                ModeController.exitAll(context)
                BubbleController.dismiss()
                OverlayManager.detachAll()
            }
        }
    }

    @Synchronized
    private fun showCoachKeyDialog(context: Context) {
        if (dialogControl != null && dialogControl!!.isAttached()) return
        val density = context.resources.displayMetrics.density
        val widthPx = (280 * density).toInt()
        val heightPx = (200 * density).toInt()

        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#FF2D2D2D"))
            setPadding((16 * density).toInt(), (16 * density).toInt(), (16 * density).toInt(), (16 * density).toInt())
            elevation = 16f
        }

        val title = TextView(context).apply {
            text = "Enter Coach API Key"
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, (12 * density).toInt())
        }
        layout.addView(title)

        val input = EditText(context).apply {
            hint = "API Key (Keystore Encrypted)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setBackgroundColor(Color.parseColor("#FF424242"))
            setPadding((10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt())
        }
        val inputParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(0, 0, 0, (12 * density).toInt())
        }
        layout.addView(input, inputParams)

        val btnLayout = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }

        val cancelBtn = Button(context).apply {
            text = "Cancel"
            setOnClickListener { dismissCoachKeyDialog() }
        }

        val saveBtn = Button(context).apply {
            text = "Save"
            setOnClickListener {
                val rawKey = input.text.toString()
                if (rawKey.isNotBlank()) {
                    val secureStore = SecureKeyStore(context)
                    val success = secureStore.saveCoachKey(rawKey)
                    if (success) {
                        LogBuffer.i(TAG, "Coach API key successfully saved to SecureKeyStore")
                    } else {
                        LogBuffer.w(TAG, "Failed to save Coach API key")
                    }
                }
                dismissCoachKeyDialog()
            }
        }

        btnLayout.addView(cancelBtn)
        btnLayout.addView(saveBtn)
        layout.addView(btnLayout)

        val control = OverlayManager.attachControl(
            context,
            WindowRole.COACH_KEY_DIALOG,
            widthPx,
            heightPx,
            layout,
            focusable = true
        )
        dialogControl = control
        LogBuffer.i(TAG, "CoachKeyDialog shown")
    }

    @Synchronized
    fun dismissCoachKeyDialog() {
        OverlayManager.detachControl(WindowRole.COACH_KEY_DIALOG)
        dialogControl = null
    }

    @Synchronized
    fun isVisible(): Boolean = menuControl?.isAttached() == true
}
