package com.cricketai.brain.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * PLAY -> consent -> capture wiring, tested without an Activity or a projection.
 */
class VisionStateTest {

    @Before
    fun setUp() {
        VisionState.resetForTest()
    }

    @Test
    fun startsIdle() {
        assertEquals(VisionState.Status.IDLE, VisionState.current())
        assertFalse(VisionState.isRunning())
        assertFalse(VisionState.isRequesting())
    }

    @Test
    fun markRequestingClaimsOnlyOnce() {
        assertTrue(VisionState.markRequesting())
        assertTrue(VisionState.isRequesting())

        // A second PLAY tap must not stack a second consent dialog.
        assertFalse(VisionState.markRequesting())
        assertEquals(VisionState.Status.REQUESTING, VisionState.current())
    }

    @Test
    fun requestingIsNotRunning() {
        VisionState.markRequesting()
        assertFalse(VisionState.isRunning())
    }

    @Test
    fun runningBlocksFurtherRequests() {
        VisionState.markRequesting()
        VisionState.markRunning()

        assertTrue(VisionState.isRunning())
        assertFalse(VisionState.isRequesting())
        assertFalse(VisionState.markRequesting())
    }

    @Test
    fun stoppedAllowsANewSession() {
        VisionState.markRequesting()
        VisionState.markRunning()
        VisionState.markStopped()

        assertEquals(VisionState.Status.IDLE, VisionState.current())
        assertFalse(VisionState.isRunning())
        assertTrue(VisionState.markRequesting())
    }

    @Test
    fun deniedConsentReturnsToIdle() {
        VisionState.markRequesting()
        // Denial path used by ProjectionRequestActivity.
        VisionState.markStopped()

        assertEquals(VisionState.Status.IDLE, VisionState.current())
        assertTrue(VisionState.markRequesting())
    }
}

class ProjectionOutcomeTest {

    @Test
    fun approvedWithTokenIsGranted() {
        val outcome = ProjectionOutcome.from(approved = true, resultCode = -1, hasResultData = true)
        assertTrue(outcome is ProjectionOutcome.Granted)
        assertEquals(-1, (outcome as ProjectionOutcome.Granted).resultCode)
    }

    @Test
    fun cancelledConsentIsDenied() {
        val outcome = ProjectionOutcome.from(approved = false, resultCode = 0, hasResultData = false)
        assertTrue(outcome is ProjectionOutcome.Denied)
        assertEquals(ProjectionOutcome.REASON_CANCELLED, (outcome as ProjectionOutcome.Denied).reason)
    }

    @Test
    fun approvedWithoutTokenIsDenied() {
        val outcome = ProjectionOutcome.from(approved = true, resultCode = -1, hasResultData = false)
        assertTrue(outcome is ProjectionOutcome.Denied)
        assertEquals(ProjectionOutcome.REASON_NO_TOKEN, (outcome as ProjectionOutcome.Denied).reason)
    }

    @Test
    fun cancelledWinsOverMissingToken() {
        // A cancel with no data must be reported as a cancel, not a token failure.
        val outcome = ProjectionOutcome.from(approved = false, resultCode = 0, hasResultData = false)
        assertEquals(ProjectionOutcome.REASON_CANCELLED, (outcome as ProjectionOutcome.Denied).reason)
    }
}

class VisionDisplaySpecTest {

    @Test
    fun validMetricsPassThrough() {
        val spec = VisionDisplaySpec.resolve(1080, 2400, 420)
        assertEquals(1080, spec.width)
        assertEquals(2400, spec.height)
        assertEquals(420, spec.densityDpi)
    }

    @Test
    fun zeroWidthFallsBack() {
        val spec = VisionDisplaySpec.resolve(0, 2400, 420)
        assertEquals(VisionDisplaySpec.FALLBACK.width, spec.width)
        assertEquals(2400, spec.height)
    }

    @Test
    fun oversizedHeightFallsBack() {
        val spec = VisionDisplaySpec.resolve(1080, 9999, 420)
        assertEquals(1080, spec.width)
        assertEquals(VisionDisplaySpec.FALLBACK.height, spec.height)
    }

    @Test
    fun densityFallsBackIndependently() {
        val spec = VisionDisplaySpec.resolve(1080, 2340, 0)
        assertEquals(1080, spec.width)
        assertEquals(2340, spec.height)
        assertEquals(VisionDisplaySpec.FALLBACK.densityDpi, spec.densityDpi)
    }

    @Test
    fun allInvalidValuesUseFallback() {
        val spec = VisionDisplaySpec.resolve(-1, -1, -1)
        assertEquals(VisionDisplaySpec.FALLBACK, spec)
    }

    @Test
    fun fallbackMatchesTheDocumentedSafeValues() {
        assertEquals(1080, VisionDisplaySpec.FALLBACK.width)
        assertEquals(2400, VisionDisplaySpec.FALLBACK.height)
        assertEquals(420, VisionDisplaySpec.FALLBACK.densityDpi)
    }
}
