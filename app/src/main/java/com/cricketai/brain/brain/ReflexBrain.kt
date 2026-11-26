package com.cricketai.brain.brain

import android.content.Context
import com.cricketai.brain.core.LogBuffer
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * ReflexBrain — hand-written RL policy network, no ML libraries.
 *
 * Topology: 16 inputs -> 8 hidden (tanh) -> 8 outputs (softmax over shot codes
 * 2..9). One REINFORCE-style policy-gradient step per confirmed ball.
 *
 * All public methods are synchronized: the agent thread reads the policy while
 * the IO thread may save/load weights. No Android type is touched on the math
 * path, so JVM unit tests can construct it directly with a seed.
 */
class ReflexBrain(
    val modelFile: File?,
    seed: Long
) {

    private val random = Random(seed)

    // Layer 1: 16 -> 8, layer 2: 8 -> 8.
    private val w1 = FloatArray(W1_SIZE)
    private val b1 = FloatArray(HIDDEN_SIZE)
    private val w2 = FloatArray(W2_SIZE)
    private val b2 = FloatArray(OUTPUT_SIZE)

    // Scratch buffers reused on every decision (guarded by the instance lock).
    private val inputs = FloatArray(INPUT_SIZE)
    private val hidden = FloatArray(HIDDEN_SIZE)
    private val logits = DoubleArray(OUTPUT_SIZE)
    private val probs = FloatArray(OUTPUT_SIZE)

    /** Exponential moving baseline for the policy-gradient advantage. */
    private var baseline = 0.0

    init {
        initWeights()
    }

    // ---------------------------------------------------------------- policy

    /** Softmax probabilities for the 8 shot actions, always summing to 1. */
    @Synchronized
    fun policy(state: FloatArray): FloatArray {
        val out = FloatArray(OUTPUT_SIZE)
        forward(state, out)
        return out
    }

    /** Allocation-free variant for the hot path; [out] must hold 8 floats. */
    @Synchronized
    fun policy(state: FloatArray, out: FloatArray): FloatArray {
        if (out.size < OUTPUT_SIZE) return policy(state)
        forward(state, out)
        return out
    }

    /** Epsilon-greedy action choice; returns a shot code in 2..9. */
    @Synchronized
    fun selectAction(state: FloatArray): Int {
        forward(state, probs)
        val index = if (random.nextDouble() < EPSILON) {
            random.nextInt(OUTPUT_SIZE)
        } else {
            argmax(probs)
        }
        return ACTIONS[index]
    }

    /**
     * One REINFORCE update: advantage = reward - discounted baseline, then a
     * gradient step on log pi(a|s). Invalid input is ignored, never applied.
     */
    @Synchronized
    fun policyGradientUpdate(state: FloatArray, action: Int, reward: Double) {
        val actionIndex = ACTIONS.indexOf(action)
        if (actionIndex < 0) {
            LogBuffer.w(TAG, "ignoring update for unknown action $action")
            return
        }
        if (!reward.isFinite()) {
            LogBuffer.w(TAG, "ignoring update with non-finite reward")
            return
        }

        val clampedReward = reward.coerceIn(-MAX_REWARD, MAX_REWARD)
        // Discounted baseline keeps the advantage centred without extra state.
        baseline = GAMMA * baseline + (1.0 - GAMMA) * clampedReward
        val advantage = (clampedReward - baseline).coerceIn(-MAX_ADVANTAGE, MAX_ADVANTAGE)
        if (advantage == 0.0) return

        forward(state, probs)

        // d log pi / d logit = (1{a==o} - p[o])
        val outputErrors = DoubleArray(OUTPUT_SIZE)
        for (o in 0 until OUTPUT_SIZE) {
            val indicator = if (o == actionIndex) 1.0 else 0.0
            outputErrors[o] = advantage * (indicator - probs[o])
        }

        // Backprop through the tanh hidden layer using the pre-update weights.
        val hiddenErrors = DoubleArray(HIDDEN_SIZE)
        for (h in 0 until HIDDEN_SIZE) {
            var sum = 0.0
            for (o in 0 until OUTPUT_SIZE) {
                sum += outputErrors[o] * w2[h * OUTPUT_SIZE + o]
            }
            val activation = hidden[h].toDouble()
            hiddenErrors[h] = sum * (1.0 - activation * activation)
        }

        for (o in 0 until OUTPUT_SIZE) {
            b2[o] = stepped(b2[o], LEARNING_RATE * outputErrors[o])
            for (h in 0 until HIDDEN_SIZE) {
                val delta = LEARNING_RATE * outputErrors[o] * hidden[h]
                w2[h * OUTPUT_SIZE + o] = stepped(w2[h * OUTPUT_SIZE + o], delta)
            }
        }
        for (h in 0 until HIDDEN_SIZE) {
            b1[h] = stepped(b1[h], LEARNING_RATE * hiddenErrors[h])
            for (i in 0 until INPUT_SIZE) {
                val delta = LEARNING_RATE * hiddenErrors[h] * inputs[i]
                w1[i * HIDDEN_SIZE + h] = stepped(w1[i * HIDDEN_SIZE + h], delta)
            }
        }
    }

    // ------------------------------------------------------------ weight I/O

    /** Flat copy of every weight/bias, used by ModelStore and the tests. */
    @Synchronized
    fun snapshotWeights(): FloatArray {
        val out = FloatArray(WEIGHT_COUNT)
        w1.copyInto(out, 0)
        b1.copyInto(out, W1_SIZE)
        w2.copyInto(out, W1_SIZE + HIDDEN_SIZE)
        b2.copyInto(out, W1_SIZE + HIDDEN_SIZE + W2_SIZE)
        return out
    }

    /** @return true when [weights] had the right size and only finite values. */
    @Synchronized
    fun restoreWeights(weights: FloatArray): Boolean {
        if (weights.size != WEIGHT_COUNT) {
            LogBuffer.w(TAG, "restore rejected: expected $WEIGHT_COUNT weights, got ${weights.size}")
            return false
        }
        for (value in weights) {
            if (!value.isFinite()) {
                LogBuffer.w(TAG, "restore rejected: non-finite weight")
                return false
            }
        }
        weights.copyInto(w1, 0, 0, W1_SIZE)
        weights.copyInto(b1, 0, W1_SIZE, W1_SIZE + HIDDEN_SIZE)
        weights.copyInto(w2, 0, W1_SIZE + HIDDEN_SIZE, W1_SIZE + HIDDEN_SIZE + W2_SIZE)
        weights.copyInto(b2, 0, W1_SIZE + HIDDEN_SIZE + W2_SIZE, WEIGHT_COUNT)
        return true
    }

    /** Writes magic + version + sizes + weights atomically (tmp file + rename). */
    @Synchronized
    fun save(file: File): Boolean {
        val target = file.absoluteFile
        return try {
            val parent: File = target.parentFile ?: File(".")
            if (!parent.exists() && !parent.mkdirs()) {
                LogBuffer.e(TAG, "save failed: cannot create ${parent.path}")
                return false
            }
            val tmp = File(parent, target.name + ".tmp")
            val buffer = ByteBuffer.allocate(HEADER_BYTES + WEIGHT_COUNT * 4)
                .order(ByteOrder.LITTLE_ENDIAN)
            buffer.putInt(MAGIC)
            buffer.putInt(VERSION)
            buffer.putInt(INPUT_SIZE)
            buffer.putInt(HIDDEN_SIZE)
            buffer.putInt(OUTPUT_SIZE)
            for (value in snapshotWeights()) buffer.putFloat(value)
            FileOutputStream(tmp).use { out ->
                out.write(buffer.array())
                out.flush()
                out.fd.sync()
            }
            if (target.exists() && !target.delete()) {
                LogBuffer.w(TAG, "save: could not delete old ${target.name}")
            }
            if (!tmp.renameTo(target)) {
                LogBuffer.e(TAG, "save failed: rename to ${target.name} failed")
                tmp.delete()
                false
            } else {
                true
            }
        } catch (t: Throwable) {
            LogBuffer.e(TAG, "save failed for ${target.name}", t)
            false
        }
    }

    /** @return true when a valid weight file was loaded; current weights kept otherwise. */
    @Synchronized
    fun load(file: File): Boolean {
        if (!file.isFile) return false
        return try {
            val bytes = file.readBytes()
            if (bytes.size != HEADER_BYTES + WEIGHT_COUNT * 4) {
                LogBuffer.w(TAG, "load rejected: unexpected size ${bytes.size}")
                return false
            }
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (buffer.int != MAGIC) {
                LogBuffer.w(TAG, "load rejected: bad magic")
                return false
            }
            if (buffer.int != VERSION) {
                LogBuffer.w(TAG, "load rejected: unsupported version")
                return false
            }
            if (buffer.int != INPUT_SIZE || buffer.int != HIDDEN_SIZE || buffer.int != OUTPUT_SIZE) {
                LogBuffer.w(TAG, "load rejected: network shape mismatch")
                return false
            }
            val incoming = FloatArray(WEIGHT_COUNT)
            for (i in incoming.indices) {
                val value = buffer.float
                if (!value.isFinite()) {
                    LogBuffer.w(TAG, "load rejected: non-finite weight at $i")
                    return false
                }
                incoming[i] = value
            }
            restoreWeights(incoming)
        } catch (t: Throwable) {
            LogBuffer.e(TAG, "load failed for ${file.name}", t)
            false
        }
    }

    /** Loads the instance's default file when present, else persists the fresh init. */
    fun loadOrInit() {
        val file = modelFile ?: return
        if (file.isFile && load(file)) {
            LogBuffer.i(TAG, "loaded weights from ${file.name}")
            return
        }
        if (file.isFile) {
            LogBuffer.w(TAG, "weight file rejected, keeping fresh init")
        }
        if (save(file)) {
            LogBuffer.i(TAG, "created fresh weights ${file.name}")
        }
    }

    // ---------------------------------------------------------------- maths

    private fun initWeights() {
        val limit1 = sqrt(6.0 / (INPUT_SIZE + HIDDEN_SIZE)).toFloat()
        val limit2 = sqrt(6.0 / (HIDDEN_SIZE + OUTPUT_SIZE)).toFloat()
        fillXavier(w1, limit1)
        fillXavier(w2, limit2)
        b1.fill(0f)
        b2.fill(0f)
        baseline = 0.0
    }

    private fun fillXavier(target: FloatArray, limit: Float) {
        for (i in target.indices) {
            target[i] = ((random.nextDouble() * 2.0 - 1.0) * limit).toFloat()
        }
    }

    private fun prepareInputs(state: FloatArray) {
        for (i in 0 until INPUT_SIZE) {
            val value = if (i < state.size) state[i] else 0f
            inputs[i] = if (value.isFinite()) value else 0f
        }
    }

    private fun forward(state: FloatArray, outProbs: FloatArray) {
        prepareInputs(state)

        for (h in 0 until HIDDEN_SIZE) {
            var sum = b1[h].toDouble()
            for (i in 0 until INPUT_SIZE) {
                sum += w1[i * HIDDEN_SIZE + h] * inputs[i]
            }
            hidden[h] = tanh(sum).toFloat()
        }

        var maxLogit = Double.NEGATIVE_INFINITY
        for (o in 0 until OUTPUT_SIZE) {
            var sum = b2[o].toDouble()
            for (h in 0 until HIDDEN_SIZE) {
                sum += w2[h * OUTPUT_SIZE + o] * hidden[h]
            }
            logits[o] = sum
            if (sum > maxLogit) maxLogit = sum
        }

        var total = 0.0
        for (o in 0 until OUTPUT_SIZE) {
            val value = exp(logits[o] - maxLogit)
            logits[o] = value
            total += value
        }
        if (!total.isFinite() || total <= 0.0) {
            val uniform = 1f / OUTPUT_SIZE
            for (o in 0 until OUTPUT_SIZE) outProbs[o] = uniform
            return
        }
        for (o in 0 until OUTPUT_SIZE) {
            outProbs[o] = (logits[o] / total).toFloat()
        }
    }

    /** Bounded gradient step: a bad input can never push weights to NaN/Inf. */
    private fun stepped(current: Float, rawDelta: Double): Float {
        val delta = if (rawDelta.isFinite()) {
            rawDelta.coerceIn(-MAX_WEIGHT_DELTA, MAX_WEIGHT_DELTA)
        } else {
            0.0
        }
        val updated = current.toDouble() + delta
        return updated.coerceIn(-MAX_WEIGHT, MAX_WEIGHT).toFloat()
    }

    private fun argmax(values: FloatArray): Int {
        var best = 0
        for (i in 1 until values.size) {
            if (values[i] > values[best]) best = i
        }
        return best
    }

    companion object {
        const val INPUT_SIZE = 16
        const val HIDDEN_SIZE = 8
        const val OUTPUT_SIZE = 8

        /** Shot codes in output order. */
        val ACTIONS = intArrayOf(2, 3, 4, 5, 6, 7, 8, 9)

        const val LEARNING_RATE = 0.001
        const val GAMMA = 0.95
        const val EPSILON = 0.1

        const val DEFAULT_FILE_NAME = "cricket_brain_weights_v6.bin"

        private const val W1_SIZE = INPUT_SIZE * HIDDEN_SIZE
        private const val W2_SIZE = HIDDEN_SIZE * OUTPUT_SIZE
        private const val WEIGHT_COUNT = W1_SIZE + HIDDEN_SIZE + W2_SIZE + OUTPUT_SIZE

        private const val MAGIC = 0x43425236 // "CBR6"
        private const val VERSION = 1
        private const val HEADER_BYTES = 5 * 4

        private const val MAX_REWARD = 50.0
        private const val MAX_ADVANTAGE = 10.0
        private const val MAX_WEIGHT_DELTA = 0.1
        private const val MAX_WEIGHT = 100.0

        private const val TAG = "ReflexBrain"

        @Volatile
        private var instance: ReflexBrain? = null

        private val lock = Any()

        /** Process-wide brain, lazily created from filesDir; IO happens once. */
        fun getInstance(context: Context): ReflexBrain {
            instance?.let { return it }
            synchronized(lock) {
                instance?.let { return it }
                val appContext = context.applicationContext ?: context
                val file = File(appContext.filesDir, DEFAULT_FILE_NAME)
                val brain = ReflexBrain(file, System.nanoTime())
                brain.loadOrInit()
                instance = brain
                return brain
            }
        }
    }
}
