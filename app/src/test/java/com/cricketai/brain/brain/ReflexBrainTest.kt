package com.cricketai.brain.brain

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.exp
import kotlin.math.tanh

class ReflexBrainTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("reflexbrain-test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun flatState(value: Float = 0.25f): FloatArray =
        FloatArray(ReflexBrain.INPUT_SIZE) { value }

    @Test
    fun softmaxProbabilitiesSumToOne() {
        val brain = ReflexBrain(File(tempDir, "w.bin"), 42L)
        val state = FloatArray(ReflexBrain.INPUT_SIZE) { it * 0.25f - 2f }

        val probs = brain.policy(state)

        assertEquals(ReflexBrain.OUTPUT_SIZE, probs.size)
        var sum = 0.0
        for (p in probs) {
            assertTrue("probability out of range: $p", p >= 0f && p <= 1f)
            sum += p
        }
        assertEquals(1.0, sum, 1e-5)
    }

    @Test
    fun zeroWeightsGiveUniformPolicy() {
        val brain = ReflexBrain(File(tempDir, "w.bin"), 7L)
        assertTrue(brain.restoreWeights(FloatArray(WEIGHT_COUNT)))

        val probs = brain.policy(flatState(3f))

        for (p in probs) {
            assertEquals(0.125, p.toDouble(), 1e-6)
        }
    }

    @Test
    fun forwardPassMatchesHandComputedSoftmax() {
        // w1[input 0][hidden 0] = 1, w2[hidden 0][output 0] = 1, everything else 0.
        val weights = FloatArray(WEIGHT_COUNT)
        weights[0] = 1f
        weights[W2_OFFSET] = 1f

        val brain = ReflexBrain(File(tempDir, "w.bin"), 1L)
        assertTrue(brain.restoreWeights(weights))

        val input = flatState(0f)
        input[0] = 0.7f
        val probs = brain.policy(input)

        val t = tanh(0.7)
        val denominator = exp(t) + 7.0
        assertEquals(exp(t) / denominator, probs[0].toDouble(), 1e-5)
        for (o in 1 until ReflexBrain.OUTPUT_SIZE) {
            assertEquals(1.0 / denominator, probs[o].toDouble(), 1e-5)
        }
    }

    @Test
    fun shortStateIsZeroPadded() {
        val brain = ReflexBrain(File(tempDir, "w.bin"), 3L)
        val full = FloatArray(ReflexBrain.INPUT_SIZE) { (it + 1) * 0.1f }
        val short = full.copyOf(5)
        val padded = FloatArray(ReflexBrain.INPUT_SIZE)
        short.copyInto(padded)

        val fromPadded = brain.policy(padded)
        val fromShort = brain.policy(short)

        for (i in fromPadded.indices) {
            assertEquals(fromPadded[i].toDouble(), fromShort[i].toDouble(), 1e-6)
        }
    }

    @Test
    fun nonFiniteStateIsSanitized() {
        val brain = ReflexBrain(File(tempDir, "w.bin"), 8L)
        val state = FloatArray(ReflexBrain.INPUT_SIZE) { Float.NaN }

        val probs = brain.policy(state)

        var sum = 0.0
        for (p in probs) {
            assertTrue("non-finite probability: $p", p.isFinite())
            sum += p
        }
        assertEquals(1.0, sum, 1e-5)
    }

    @Test
    fun saveLoadRoundTripPreservesWeights() {
        val brain = ReflexBrain(null, 11L)
        brain.policyGradientUpdate(flatState(0.4f), 6, 4.0)
        val before = brain.snapshotWeights()

        val file = File(tempDir, "weights.bin")
        assertTrue(brain.save(file))
        assertTrue(file.isFile)

        val other = ReflexBrain(file, 99L)
        assertTrue(other.load(file))
        val after = other.snapshotWeights()

        assertEquals(before.size, after.size)
        for (i in before.indices) {
            assertEquals(before[i].toDouble(), after[i].toDouble(), 1e-6)
        }
    }

    @Test
    fun loadRejectsMissingAndCorruptFiles() {
        val brain = ReflexBrain(File(tempDir, "w.bin"), 5L)

        assertFalse(brain.load(File(tempDir, "does-not-exist.bin")))

        val corrupt = File(tempDir, "corrupt.bin")
        corrupt.writeBytes(ByteArray(32))
        assertFalse(brain.load(corrupt))
    }

    @Test
    fun restoreRejectsWrongSizeAndNonFiniteWeights() {
        val brain = ReflexBrain(File(tempDir, "w.bin"), 6L)

        assertFalse(brain.restoreWeights(FloatArray(3)))

        val bad = FloatArray(WEIGHT_COUNT)
        bad[10] = Float.NaN
        assertFalse(brain.restoreWeights(bad))
    }

    @Test
    fun selectActionAlwaysReturnsAShotCode() {
        val brain = ReflexBrain(File(tempDir, "w.bin"), 13L)
        val seen = HashSet<Int>()

        repeat(300) {
            seen.add(brain.selectAction(flatState(0.1f)))
        }

        assertTrue(seen.all { it in 2..9 })
        assertTrue("epsilon exploration should try more than one shot", seen.size > 1)
    }

    @Test
    fun invalidUpdateIsIgnored() {
        val brain = ReflexBrain(File(tempDir, "w.bin"), 17L)
        val before = brain.snapshotWeights()

        brain.policyGradientUpdate(flatState(), 1, 5.0) // action 1 is not a shot code
        brain.policyGradientUpdate(flatState(), 4, Double.NaN)

        val after = brain.snapshotWeights()
        for (i in before.indices) {
            assertEquals(before[i].toDouble(), after[i].toDouble(), 0.0)
        }
    }

    @Test
    fun validUpdateChangesWeightsAndStaysFinite() {
        val brain = ReflexBrain(File(tempDir, "w.bin"), 19L)
        val before = brain.snapshotWeights()

        brain.policyGradientUpdate(flatState(0.6f), 7, 6.0)

        val after = brain.snapshotWeights()
        var changed = false
        for (i in before.indices) {
            assertTrue(after[i].isFinite())
            if (before[i] != after[i]) changed = true
        }
        assertTrue(changed)
    }

    private companion object {
        // 16*8 weights + 8 biases + 8*8 weights + 8 biases.
        const val WEIGHT_COUNT = 208

        // w2 starts after w1 (128 floats) and b1 (8 floats).
        const val W2_OFFSET = 136
    }
}
