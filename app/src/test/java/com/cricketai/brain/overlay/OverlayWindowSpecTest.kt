package com.cricketai.brain.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayWindowSpecTest {

    @Test
    fun r1ValidationAllowsCalScreenOnlyInCalMode() {
        // CAL screen during CAL mode is valid
        assertTrue(OverlayWindowSpec.validateR1(WindowRole.CALIBRATION_SCREEN, 1, true))

        // CAL screen outside CAL mode is invalid
        assertFalse(OverlayWindowSpec.validateR1(WindowRole.CALIBRATION_SCREEN, 0, true))

        // Full-screen non-CAL window that is touchable is invalid
        assertFalse(OverlayWindowSpec.validateR1(WindowRole.BUBBLE, 1, true))
    }

    @Test
    fun r2ValidationEnforcesVisualLayerNotTouchable() {
        val validFlags = OverlayWindowSpecConstants.FLAG_NOT_TOUCHABLE or OverlayWindowSpecConstants.FLAG_NOT_FOCUSABLE
        assertTrue(OverlayWindowSpec.validateR2(WindowRole.VISUAL_LAYER, validFlags))

        val invalidFlags = OverlayWindowSpecConstants.FLAG_NOT_FOCUSABLE // Missing FLAG_NOT_TOUCHABLE
        assertFalse(OverlayWindowSpec.validateR2(WindowRole.VISUAL_LAYER, invalidFlags))
    }

    @Test
    fun r3ValidationEnforcesBoundedDimensionsForControls() {
        // Valid control size
        assertTrue(OverlayWindowSpec.validateR3(WindowRole.BUBBLE, 64, 64))
        assertTrue(OverlayWindowSpec.validateR3(WindowRole.COACH_KEY_DIALOG, 300, 200))

        // Invalid zero or negative dimensions
        assertFalse(OverlayWindowSpec.validateR3(WindowRole.BUBBLE, 0, 64))
        assertFalse(OverlayWindowSpec.validateR3(WindowRole.RADIAL_MENU, 100, -10))
    }

    @Test
    fun factoryVisualLayerCreatesCorrectSpec() {
        val spec = OverlayWindowSpec.visualLayer(1080, 2400)
        assertEquals(WindowRole.VISUAL_LAYER, spec.role)
        assertEquals(1080, spec.width)
        assertEquals(2400, spec.height)
        assertTrue((spec.flags and OverlayWindowSpecConstants.FLAG_NOT_TOUCHABLE) != 0)
    }

    @Test
    fun factoryCalScreenCreatesCorrectSpecWhenCalMode() {
        val spec = OverlayWindowSpec.calScreen(1080, 2400, true)
        assertEquals(WindowRole.CALIBRATION_SCREEN, spec.role)
        // Cal screen should NOT be force-not-touchable
        assertFalse((spec.flags and OverlayWindowSpecConstants.FLAG_NOT_TOUCHABLE) != 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun factoryCalScreenThrowsWhenNotCalMode() {
        OverlayWindowSpec.calScreen(1080, 2400, false)
    }

    @Test
    fun factoryControlWindowCreatesBoundedControl() {
        val spec = OverlayWindowSpec.controlWindow(WindowRole.BUBBLE, 64, 64, focusable = false)
        assertEquals(WindowRole.BUBBLE, spec.role)
        assertEquals(64, spec.width)
        assertEquals(64, spec.height)
        assertTrue((spec.flags and OverlayWindowSpecConstants.FLAG_NOT_FOCUSABLE) != 0)
    }

    @Test
    fun factoryControlWindowAllowsFocusableForDialog() {
        val spec = OverlayWindowSpec.controlWindow(WindowRole.COACH_KEY_DIALOG, 400, 300, focusable = true)
        assertEquals(WindowRole.COACH_KEY_DIALOG, spec.role)
        // Focusable means FLAG_NOT_FOCUSABLE is NOT set
        assertFalse((spec.flags and OverlayWindowSpecConstants.FLAG_NOT_FOCUSABLE) != 0)
    }

    // ──────────────────────────────────────────────────────────────────────
    // Step 8d/8e additions

    @Test
    fun rewardPadIsABoundedTouchableControl() {
        val spec = OverlayWindowSpec.controlWindow(WindowRole.REWARD_PAD, 320, 108, focusable = false)

        assertEquals(WindowRole.REWARD_PAD, spec.role)
        assertTrue(OverlayWindowSpec.validateR3(WindowRole.REWARD_PAD, 320, 108))
        assertFalse(OverlayWindowSpec.validateR3(WindowRole.REWARD_PAD, 0, 108))
        assertFalse((spec.flags and OverlayWindowSpecConstants.FLAG_NOT_TOUCHABLE) != 0)
    }

    @Test
    fun statusChipControlIsNeverTouchable() {
        val spec = OverlayWindowSpec.controlWindow(
            WindowRole.STATUS_CHIP,
            236,
            40,
            focusable = false,
            touchable = false
        )

        assertTrue((spec.flags and OverlayWindowSpecConstants.FLAG_NOT_TOUCHABLE) != 0)
        assertTrue((spec.flags and OverlayWindowSpecConstants.FLAG_NOT_FOCUSABLE) != 0)
        assertTrue(OverlayWindowSpec.validateR2(WindowRole.VISUAL_LAYER, spec.flags or OverlayWindowSpecConstants.FLAG_NOT_TOUCHABLE))
    }

    @Test
    fun statusChipFactoryMatchesTheNotTouchableControl() {
        val fromFactory = OverlayWindowSpec.statusChip(236, 40)
        val fromControl = OverlayWindowSpec.controlWindow(
            WindowRole.STATUS_CHIP,
            236,
            40,
            focusable = false,
            touchable = false
        )

        assertEquals(fromFactory.flags, fromControl.flags)
        assertEquals(fromFactory.width, fromControl.width)
        assertEquals(fromFactory.height, fromControl.height)
    }
}
