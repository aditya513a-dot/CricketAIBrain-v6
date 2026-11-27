package com.cricketai.brain.vision

import com.cricketai.brain.core.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CalibrationPrefsTest {

    private fun prefs(): Prefs = Prefs.fromBaseDir(File("unused"))

    @Test
    fun emptyPrefsFallBackToTheDefaultCalibration() {
        val store = prefs()

        assertEquals(CalibrationData.DEFAULT, CalibrationData.fromPrefs(store))
        assertFalse(CalibrationData.isCalibrated(store))
    }

    @Test
    fun everyRegionSurvivesARoundTrip() {
        val store = prefs()
        val data = CalibrationData(
            screenWidth = 1080,
            screenHeight = 2340,
            aimRegion = CalRect(10, 20, 30, 40),
            scoreRegion = CalRect(50, 60, 70, 80),
            wicketRegion = CalRect(90, 100, 110, 120),
            meterRegion = CalRect(130, 140, 150, 160)
        )

        data.saveToPrefs(store)

        assertTrue(CalibrationData.isCalibrated(store))
        assertEquals(data, CalibrationData.fromPrefs(store))
    }

    @Test
    fun missingMeterRegionFallsBackToTheDerivedEmptyRect() {
        val store = prefs()
        CalibrationData(
            screenWidth = 720,
            screenHeight = 1280,
            aimRegion = CalRect(1, 2, 3, 4),
            scoreRegion = CalRect(5, 6, 7, 8),
            wicketRegion = CalRect(9, 10, 11, 12)
        ).saveToPrefs(store)

        val loaded = CalibrationData.fromPrefs(store)

        assertEquals(CalRect(0, 0, 0, 0), loaded.meterRegion)
        assertEquals(720, loaded.screenWidth)
        assertEquals(1280, loaded.screenHeight)
    }

    @Test
    fun partiallySavedCalibrationKeepsDefaultsForMissingRegions() {
        val store = prefs()
        store.putInt(CalibrationData.PREFIX_AIM + "_l", 1)
        store.putInt(CalibrationData.PREFIX_AIM + "_t", 2)
        store.putInt(CalibrationData.PREFIX_AIM + "_r", 3)
        store.putInt(CalibrationData.PREFIX_AIM + "_b", 4)

        val loaded = CalibrationData.fromPrefs(store)

        assertEquals(CalRect(1, 2, 3, 4), loaded.aimRegion)
        assertEquals(CalibrationData.DEFAULT.scoreRegion, loaded.scoreRegion)
        assertEquals(CalibrationData.DEFAULT.wicketRegion, loaded.wicketRegion)
    }
}
