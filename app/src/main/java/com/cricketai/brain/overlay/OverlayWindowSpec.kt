package com.cricketai.brain.overlay

/**
 * OverlayWindowSpec: enforces Hard Rules R1, R2, and R3 for all overlay windows.
 * Uses explicit integer flag constants matching WindowManager.LayoutParams so that all
 * specifications and policy validations run in pure JVM unit tests without Android framework dependencies.
 */
object OverlayWindowSpecConstants {
    // Window types & flags
    const val TYPE_APPLICATION_OVERLAY = 2038
    const val FLAG_NOT_FOCUSABLE = 8
    const val FLAG_NOT_TOUCHABLE = 16
    const val FLAG_LAYOUT_IN_SCREEN = 256
    const val LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS = 3
}

enum class WindowRole {
    VISUAL_LAYER,
    CALIBRATION_SCREEN,
    BUBBLE,
    RADIAL_MENU,
    AIM_PAD,
    BUTTON_A,
    BUTTON_B,
    BUTTON_X,
    BUTTON_Y,
    REWARD_PAD,
    COACH_KEY_DIALOG,
    STATUS_CHIP,
    DEBUG_DOT
}

data class OverlaySpec(
    val role: WindowRole,
    val width: Int,
    val height: Int,
    val type: Int = OverlayWindowSpecConstants.TYPE_APPLICATION_OVERLAY,
    val flags: Int,
    val cutoutMode: Int = OverlayWindowSpecConstants.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
)

object OverlayWindowSpec {

    /**
     * Hard Rule R1: Only one full-screen touchable window may ever exist: the CAL (calibration) screen,
     * and only during calibration. When CAL ends, the window is removed.
     */
    fun validateR1(role: WindowRole, isCalMode: Int, isFullScreen: Boolean): Boolean {
        if (isFullScreen && role != WindowRole.CALIBRATION_SCREEN) {
            // Full-screen non-CAL windows must never be touchable (must have FLAG_NOT_TOUCHABLE set)
            return false
        }
        if (role == WindowRole.CALIBRATION_SCREEN && isCalMode == 0) {
            return false // CAL screen is strictly only valid in CAL mode
        }
        return true
    }

    /**
     * Hard Rule R2: The visual layer (REC pad graphics, crosshair, status) is always FLAG_NOT_TOUCHABLE.
     * Never toggle that flag.
     */
    fun validateR2(role: WindowRole, flags: Int): Boolean {
        if (role == WindowRole.VISUAL_LAYER) {
            val isNotTouchable = (flags and OverlayWindowSpecConstants.FLAG_NOT_TOUCHABLE) != 0
            return isNotTouchable
        }
        return true
    }

    /**
     * Hard Rule R3: Every interactive control (bubble, radial menu, AIM pad, A/B/X/Y, dialogs) is its
     * own small window, exactly the size of the control. Touches outside a control must always reach the game.
     */
    fun validateR3(role: WindowRole, width: Int, height: Int): Boolean {
        when (role) {
            WindowRole.VISUAL_LAYER, WindowRole.CALIBRATION_SCREEN -> {
                // Full-screen roles are governed by R1, not R3 bounds
                return true
            }
            WindowRole.BUBBLE, WindowRole.RADIAL_MENU, WindowRole.AIM_PAD,
            WindowRole.BUTTON_A, WindowRole.BUTTON_B, WindowRole.BUTTON_X,
            WindowRole.BUTTON_Y, WindowRole.REWARD_PAD, WindowRole.COACH_KEY_DIALOG,
            WindowRole.STATUS_CHIP, WindowRole.DEBUG_DOT -> {
                return width > 0 && height > 0
            }
        }
    }

    // Factory methods for creating validated specs

    fun visualLayer(screenWidth: Int, screenHeight: Int): OverlaySpec {
        val flags = OverlayWindowSpecConstants.FLAG_NOT_TOUCHABLE or
                    OverlayWindowSpecConstants.FLAG_NOT_FOCUSABLE or
                    OverlayWindowSpecConstants.FLAG_LAYOUT_IN_SCREEN
        val spec = OverlaySpec(
            role = WindowRole.VISUAL_LAYER,
            width = screenWidth,
            height = screenHeight,
            flags = flags
        )
        require(validateR2(spec.role, spec.flags)) { "R2 Violation: VisualLayer must be FLAG_NOT_TOUCHABLE" }
        return spec
    }

    fun calScreen(screenWidth: Int, screenHeight: Int, isCalMode: Boolean): OverlaySpec {
        require(isCalMode) { "R1 Violation: CAL screen can only be created during CAL mode" }
        val flags = OverlayWindowSpecConstants.FLAG_LAYOUT_IN_SCREEN // Touchable (NOT FLAG_NOT_TOUCHABLE)
        val spec = OverlaySpec(
            role = WindowRole.CALIBRATION_SCREEN,
            width = screenWidth,
            height = screenHeight,
            flags = flags
        )
        require(validateR1(spec.role, if (isCalMode) 1 else 0, true)) { "R1 Violation" }
        return spec
    }

    fun controlWindow(
        role: WindowRole,
        widthPx: Int,
        heightPx: Int,
        focusable: Boolean = false,
        touchable: Boolean = true
    ): OverlaySpec {
        require(role != WindowRole.VISUAL_LAYER && role != WindowRole.CALIBRATION_SCREEN) {
            useControlWindowForControlsOnly(role)
        }
        require(widthPx > 0 && heightPx > 0) { "R3 Violation: Control window dimensions must be > 0" }

        var flags = OverlayWindowSpecConstants.FLAG_LAYOUT_IN_SCREEN
        if (!focusable) {
            flags = flags or OverlayWindowSpecConstants.FLAG_NOT_FOCUSABLE
        }
        // Status-style controls are visual only: never steal a touch from the game.
        if (!touchable) {
            flags = flags or OverlayWindowSpecConstants.FLAG_NOT_TOUCHABLE
        }

        val spec = OverlaySpec(
            role = role,
            width = widthPx,
            height = heightPx,
            flags = flags
        )
        require(validateR3(spec.role, spec.width, spec.height)) { "R3 Violation: invalid bounds" }
        return spec
    }

    private fun useControlWindowForControlsOnly(role: WindowRole): String {
        return "Use specific factory methods for full-screen roles like $role"
    }

    fun statusChip(widthPx: Int, heightPx: Int): OverlaySpec {
        val flags = OverlayWindowSpecConstants.FLAG_NOT_TOUCHABLE or
                    OverlayWindowSpecConstants.FLAG_NOT_FOCUSABLE or
                    OverlayWindowSpecConstants.FLAG_LAYOUT_IN_SCREEN
        val spec = OverlaySpec(
            role = WindowRole.STATUS_CHIP,
            width = widthPx,
            height = heightPx,
            flags = flags
        )
        require(widthPx > 0 && heightPx > 0) { "StatusChip bounds must be > 0" }
        return spec
    }
}
