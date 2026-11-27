package com.cricketai.brain.brain

/**
 * Turns recorded (REC) samples into a supervised bootstrap for the policy net.
 *
 * AGENTS.md §6 asks for imitation training after a REC session. Each labelled
 * sample is fed through the same policy-gradient path with a positive reward so
 * the net starts out preferring the shot the owner actually played, no extra
 * loss code or new network needed.
 */
object ImitationBootstrap {

    /** Reward assigned to every owner-labelled shot. */
    const val IMITATION_REWARD = 3.0

    /**
     * Filters samples that the network can actually learn from: a valid shot
     * code and a full 16-feature state. Samples written before the state
     * extractor existed (all-zero placeholder) are skipped.
     */
    fun eligibleSamples(
        samples: List<TrainingLog.TrainingSample>
    ): List<TrainingLog.TrainingSample> = samples.filter { sample ->
        sample.shot in ReflexBrain.ACTIONS &&
            sample.state.size >= ReflexBrain.INPUT_SIZE &&
            sample.state.all { it.isFinite() } &&
            sample.state.any { it != 0f }
    }

    /**
     * Applies imitation to [brain] in place.
     *
     * @return number of gradient steps actually applied, so the caller can log
     *   "learned from N samples" and tests can assert the work happened.
     */
    fun train(
        brain: ReflexBrain,
        samples: List<TrainingLog.TrainingSample>,
        epochs: Int = 1,
        reward: Double = IMITATION_REWARD
    ): Int {
        val usable = eligibleSamples(samples)
        if (usable.isEmpty() || epochs <= 0) return 0

        var applied = 0
        repeat(epochs) {
            for (sample in usable) {
                brain.policyGradientUpdate(sample.state, sample.shot, reward)
                applied++
            }
        }
        return applied
    }
}
