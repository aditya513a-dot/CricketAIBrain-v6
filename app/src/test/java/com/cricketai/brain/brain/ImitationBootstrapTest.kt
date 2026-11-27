package com.cricketai.brain.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Arrays

class ImitationBootstrapTest {

    private lateinit var brain: ReflexBrain

    @Before
    fun setUp() {
        brain = ReflexBrain(null, 11L)
    }

    private fun sample(
        shot: Int,
        state: FloatArray = FloatArray(ReflexBrain.INPUT_SIZE) { (it + 1) * 0.05f }
    ): TrainingLog.TrainingSample = TrainingLog.TrainingSample(
        ts = 0L,
        shot = shot,
        x = 0,
        y = 0,
        meter = TrainingLog.MeterInfo(0xFF00FF00.toInt(), 0.5f),
        state = state,
        sessionId = "rec_test"
    )

    @Test
    fun trainChangesWeightsAndReportsEveryStep() {
        val before = brain.snapshotWeights()
        val applied = ImitationBootstrap.train(
            brain,
            listOf(sample(2), sample(3), sample(6))
        )

        assertEquals(3, applied)
        assertFalse(
            "imitation must actually move the policy",
            Arrays.equals(before, brain.snapshotWeights())
        )
    }

    @Test
    fun invalidSamplesAreFilteredOut() {
        val invalid = listOf(
            sample(shot = 1),                                     // not a shot action
            sample(shot = 10),                                    // not a shot action
            sample(shot = 3, state = FloatArray(4)),              // wrong feature count
            sample(shot = 3, state = FloatArray(16)),             // old all-zero placeholder
            sample(shot = 3, state = FloatArray(16) { 0.5f }.also { it[2] = Float.NaN })
        )

        assertEquals(0, ImitationBootstrap.eligibleSamples(invalid).size)
        val before = brain.snapshotWeights()
        assertEquals(0, ImitationBootstrap.train(brain, invalid))
        assertTrue(Arrays.equals(before, brain.snapshotWeights()))
    }

    @Test
    fun zeroSamplesOrZeroEpochsIsANoOp() {
        assertEquals(0, ImitationBootstrap.train(brain, emptyList()))
        assertEquals(0, ImitationBootstrap.train(brain, listOf(sample(3)), epochs = 0))
    }

    @Test
    fun epochsRepeatTheSupervisedPass() {
        val samples = listOf(sample(2), sample(5))
        assertEquals(4, ImitationBootstrap.train(brain, samples, epochs = 2))
    }

    @Test
    fun onlyUsableSamplesAreCounted() {
        val mixed = listOf(
            sample(2),
            sample(shot = 1, state = FloatArray(16) { 0.2f }),
            sample(4),
            sample(shot = 9, state = FloatArray(3))
        )

        assertEquals(2, ImitationBootstrap.eligibleSamples(mixed).size)
        assertEquals(2, ImitationBootstrap.train(brain, mixed))
    }
}
