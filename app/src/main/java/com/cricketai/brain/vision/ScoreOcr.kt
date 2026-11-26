package com.cricketai.brain.vision

/**
 * Lightweight pixel-diff / digit template matching OCR on the score region,
 * hardened with 2-frame debounce and impossible-delta guard (> 7 runs rejected).
 */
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
