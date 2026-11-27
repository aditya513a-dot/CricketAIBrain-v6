package com.cricketai.brain.vision

/**
 * Legacy score debounce helper.
 *
 * Superseded by [com.cricketai.brain.agent.RewardDetector], which adds the
 * >7-run guard, backwards/jump resync, wicket confirmation and the ball reward
 * pipeline. Kept only so old calibration notes still compile; the agent path
 * must use RewardDetector.
 */
@Deprecated(
    message = "Use RewardDetector: it owns debounce, jump guards, resync and rewards.",
    replaceWith = ReplaceWith(
        "RewardDetector",
        "com.cricketai.brain.agent.RewardDetector"
    )
)
class ScoreOcr {
    private var lastConfirmedScore = 0
    private var pendingCandidateScore = -1
    private var pendingCandidateCount = 0

    /**
     * Feeds a raw OCR reading from the score region.
     * Returns the confirmed score only when 2 consecutive reads match.
     */
    fun feedRawReading(rawScore: Int): Int {
        if (rawScore < 0) return lastConfirmedScore

        // Guard against impossible single-ball jumps (> 7 runs)
        if (lastConfirmedScore > 0 && (rawScore - lastConfirmedScore) > 7) {
            // Suspicious score jump rejected, keep last confirmed
            return lastConfirmedScore
        }

        if (rawScore == pendingCandidateScore) {
            pendingCandidateCount++
            if (pendingCandidateCount >= 2) {
                lastConfirmedScore = pendingCandidateScore
            }
        } else {
            pendingCandidateScore = rawScore
            pendingCandidateCount = 1
        }

        return lastConfirmedScore
    }

    fun reset(initialScore: Int = 0) {
        lastConfirmedScore = initialScore
        pendingCandidateScore = -1
        pendingCandidateCount = 0
    }
}
