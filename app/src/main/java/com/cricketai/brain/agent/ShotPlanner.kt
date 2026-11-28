package com.cricketai.brain.agent

import com.cricketai.brain.brain.ReflexBrain
import com.cricketai.brain.brain.StrategyConfig
import com.cricketai.brain.vision.CalRect
import com.cricketai.brain.vision.CalibrationData
import java.util.Random

/** One fully resolved shot: what to play and where to tap. */
data class ShotDecision(
    val actionIndex: Int,
    val shot: Int,
    val aimX: Float,
    val aimY: Float,
    val shotX: Float,
    val shotY: Float,
    val tapDurationMs: Long,
    /**
     * Unbiased policy output, captured before the coach bias is applied.
     * The RL update must use this array, never the biased probabilities.
     */
    val rawProbs: FloatArray
)

/**
 * Deterministic 4x2 shot-button grid inside the bottom band of the calibrated
 * aim region. Pure arithmetic so the layout can be unit tested; the constants
 * are the first thing to tune after a real-device run.
 */
object ShotLayout {

    private const val COLUMNS = 4
    private const val ROWS = 2
    private const val INSET_PX = 12
    private const val BAND_START_PERCENT = 60

    fun point(shot: Int, aim: CalRect): GesturePoint {
        val rawIndex = ReflexBrain.ACTIONS.indexOf(shot)
        val index = if (rawIndex < 0) 0 else rawIndex

        val width = aim.right - aim.left
        val height = aim.bottom - aim.top
        if (width <= 2 * INSET_PX || height <= 2 * INSET_PX) return centre(aim)

        val bandTop = aim.top + (height * BAND_START_PERCENT) / 100
        val usableWidth = width - 2 * INSET_PX
        val usableHeight = (aim.bottom - bandTop) - 2 * INSET_PX
        val cellWidth = usableWidth / COLUMNS
        val cellHeight = usableHeight / ROWS
        if (cellWidth <= 0 || cellHeight <= 0) return centre(aim)

        val column = index % COLUMNS
        val row = index / COLUMNS
        val x = aim.left + INSET_PX + column * cellWidth + cellWidth / 2
        val y = bandTop + INSET_PX + row * cellHeight + cellHeight / 2
        return GesturePoint(x.toFloat(), y.toFloat())
    }

    private fun centre(aim: CalRect) =
        GesturePoint((aim.left + aim.right) / 2f, (aim.top + aim.bottom) / 2f)
}

/**
 * Turns a 16-feature state into a concrete tap plan.
 *
 * Action selection uses the coach-biased probabilities, while [ShotDecision.rawProbs]
 * keeps the untouched policy output for the later policy-gradient step.
 */
class ShotPlanner(
    private val brain: ReflexBrain,
    private val calibration: CalibrationData,
    private val random: Random = Random(0L),
    private val epsilon: Double = ReflexBrain.EPSILON
) {

    fun decide(
        state: FloatArray,
        strategy: StrategyConfig.Strategy,
        calibration: CalibrationData = this.calibration
    ): ShotDecision {
        val rawProbs = brain.policy(state)
        val biased = strategy.applyBias(rawProbs)
        val index = if (random.nextDouble() < epsilon) {
            random.nextInt(biased.size)
        } else {
            argmax(biased)
        }

        val shot = ReflexBrain.ACTIONS[index]
        val aim = calibration.aimStick ?: CalibrationData.Default.defaultAimStick(calibration.aimRegion)
        val aimX = (aim.left + aim.right) / 2f
        val aimY = (aim.top + aim.bottom) / 2f
        val buttonAim: CalRect? = if (shot in 2..5) {
            CalibrationData.Default.buttonRectFor(shot)
                ?: CalibrationData.Default.defaultButtonRect(calibration.aimRegion, CalibrationData.Default.defaultButtonColumn(shot))
        } else {
            null
        }
        // Shots 6..9 (lofted / flicked) have no physical button: they are aimed
        // through the calibrated AIM stick instead.
        val shotPoint = GesturePoint(
            if (buttonAim == null) aimX else (buttonAim.left + buttonAim.right) / 2f,
            if (buttonAim == null) aimY else (buttonAim.top + buttonAim.bottom) / 2f
        )
        val duration = (BASE_TAP_MS + strategy.timingOffsetMs).coerceIn(MIN_TAP_MS, MAX_TAP_MS)

        return ShotDecision(
            actionIndex = index,
            shot = shot,
            aimX = aimX,
            aimY = aimY,
            shotX = shotPoint.x,
            shotY = shotPoint.y,
            tapDurationMs = duration,
            rawProbs = rawProbs
        )
    }

    /**
     * Bowling / delivery intent: maps the coach aggression onto a physical shot
     * button (B = Yorker, A = Full, X = Good, Y = Short) and aims the line through
     * the calibrated AIM stick.
     */
    fun decideDelivery(
        state: FloatArray,
        strategy: StrategyConfig.Strategy,
        calibration: CalibrationData = this.calibration
    ): ShotDecision {
        val rawProbs = brain.policy(state)
        val aggression = strategy.aggression
        val buttonShot = when {
            aggression >= 0.7 -> 3 // B -> Yorker
            aggression >= 0.4 -> 2 // A -> Full
            aggression >= 0.2 -> 4 // X -> Good
            else -> 5                // Y -> Short
        }
        val aim = calibration.aimStick ?: CalibrationData.Default.defaultAimStick(calibration.aimRegion)
        val buttonAim = CalibrationData.Default.buttonRectFor(buttonShot)
            ?: CalibrationData.Default.defaultButtonRect(calibration.aimRegion, CalibrationData.Default.defaultButtonColumn(buttonShot))

        return ShotDecision(
            actionIndex = 0,
            shot = buttonShot,
            aimX = (aim.left + aim.right) / 2f,
            aimY = (aim.top + aim.bottom) / 2f,
            shotX = (buttonAim.left + buttonAim.right) / 2f,
            shotY = (buttonAim.top + buttonAim.bottom) / 2f,
            tapDurationMs = (BASE_TAP_MS + strategy.timingOffsetMs).coerceIn(MIN_TAP_MS, MAX_TAP_MS),
            rawProbs = rawProbs
        )
    }

    private fun argmax(values: FloatArray): Int {
        var best = 0
        for (i in 1 until values.size) {
            if (values[i] > values[best]) best = i
        }
        return best
    }

    companion object {
        const val BASE_TAP_MS = 50L
        const val MIN_TAP_MS = 20L
        const val MAX_TAP_MS = 200L
    }
}
