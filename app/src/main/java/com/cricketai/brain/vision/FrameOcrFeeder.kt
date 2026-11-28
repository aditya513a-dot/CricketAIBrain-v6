package com.cricketai.brain.vision

import com.cricketai.brain.agent.GameFrame

/**
 * Throttled bridge between the captured frames and the score/wicket readers.
 *
 * The agent tick runs at 30 FPS, but OCR is expensive and the reward detector only
 * needs a reading roughly twice a second. This class owns that cadence and returns
 * `null` for a slot it did not read, so the caller feeds nothing instead of feeding
 * a stale or made-up value.
 *
 * Pure Kotlin: no Android types, fully JVM-testable.
 */
class FrameOcrFeeder(
    private val scoreReader: ScoreRegionReader = ScoreRegionReader(),
    private val wicketReader: WicketRegionReader = WicketRegionReader(),
    private val scoreEveryNFrames: Int = DEFAULT_SCORE_FRAME_INTERVAL,
    private val wicketEveryNFrames: Int = DEFAULT_WICKET_FRAME_INTERVAL
) {

    /** One observation slot. `null` means "not read this frame" or "unreadable". */
    data class Observation(
        val score: Int?,
        val wicketVisible: Boolean?
    )

    private var frames = 0L

    init {
        require(scoreEveryNFrames > 0) { "scoreEveryNFrames must be positive" }
        require(wicketEveryNFrames > 0) { "wicketEveryNFrames must be positive" }
    }

    fun observe(frame: GameFrame, calibration: CalibrationData): Observation {
        frames++
        val score = if (frames % scoreEveryNFrames == 0L) {
            scoreReader.read(frame, calibration.scoreRegion)
        } else {
            null
        }
        val wicket = if (frames % wicketEveryNFrames == 0L) {
            wicketReader.isWicketVisible(frame, calibration.wicketRegion)
        } else {
            null
        }
        return Observation(score, wicket)
    }

    /** New session / recalibration: forget the wicket baseline and the cadence. */
    fun reset() {
        frames = 0L
        wicketReader.reset()
    }

    companion object {
        /** ~500 ms at 30 FPS: two reads give the reward detector its debounce pair. */
        const val DEFAULT_SCORE_FRAME_INTERVAL = 15

        /** ~166 ms at 30 FPS: two reads confirm a wicket banner quickly. */
        const val DEFAULT_WICKET_FRAME_INTERVAL = 5
    }
}
