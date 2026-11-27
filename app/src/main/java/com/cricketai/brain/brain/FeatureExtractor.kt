package com.cricketai.brain.brain

import com.cricketai.brain.agent.GameFrame
import com.cricketai.brain.agent.GameState
import com.cricketai.brain.vision.CalRect
import com.cricketai.brain.vision.CalibrationData

/** Meter colour + position read from the meter strip. */
data class MeterReading(
    val position: Float,
    val red: Float,
    val green: Float,
    val blue: Float
) {
    companion object {
        val NONE = MeterReading(0f, 0f, 0f, 0f)
    }
}

/** Ball centroid inside the aim region, plus frame-to-frame movement. */
data class BallPosition(
    val x: Float,
    val y: Float,
    val dx: Float,
    val dy: Float,
    val found: Boolean
) {
    companion object {
        val MISSING = BallPosition(-1f, -1f, 0f, 0f, false)
    }
}

/**
 * Builds the 16-feature state vector consumed by ReflexBrain.
 *
 * The extractor is deliberately simple and deterministic: the meter is the most
 * saturated strip, the ball is the brightest low-saturation blob. No ML, no
 * allocation beyond the returned array, no Android types.
 *
 * Feature order (see [FEATURE_COUNT]):
 *  0 meter position, 1-3 meter r/g/b, 4-5 ball x/y (normalised, -1 if absent),
 *  6-7 ball dx/dy, 8 last shot, 9 last runs, 10 last wicket, 11 score,
 *  12 wickets, 13 overs, 14 run rate, 15 balls since wicket.
 */
class FeatureExtractor(
    private val pixelStep: Int = 2,
    private val meterSaturationThreshold: Int = 40,
    private val ballSaturationLimit: Int = 60,
    private val ballLuminanceThreshold: Int = 60
) {

    private var previousBallX = 0f
    private var previousBallY = 0f
    private var previousBallFound = false

    init {
        require(pixelStep > 0) { "pixelStep must be positive" }
    }

    fun extract(
        frame: GameFrame,
        calibration: CalibrationData,
        snapshot: GameState.Snapshot
    ): FloatArray {
        val meterRegion = resolveMeterRegion(calibration)
        val meter = readMeter(frame, meterRegion)
        val ball = trackBall(frame, calibration.aimRegion)

        val out = FloatArray(FEATURE_COUNT)

        out[F_METER_POSITION] = clamp01(meter.position)
        out[F_METER_RED] = clamp01(meter.red)
        out[F_METER_GREEN] = clamp01(meter.green)
        out[F_METER_BLUE] = clamp01(meter.blue)

        if (ball.found) {
            out[F_BALL_X] = clamp01(ball.x)
            out[F_BALL_Y] = clamp01(ball.y)
        } else {
            out[F_BALL_X] = -1f
            out[F_BALL_Y] = -1f
        }
        out[F_BALL_DX] = clampSymmetric(ball.dx)
        out[F_BALL_DY] = clampSymmetric(ball.dy)

        val last = snapshot.lastSix.lastOrNull()
        out[F_LAST_SHOT] = last?.let { ((it.shot - 2).toFloat() / 7f).coerceIn(0f, 1f) } ?: 0f
        out[F_LAST_RUNS] = last?.let { (it.runs.toFloat() / 6f).coerceIn(0f, 1f) } ?: 0f
        out[F_LAST_WICKET] = if (last?.wicket == true) 1f else 0f

        out[F_SCORE] = (snapshot.score.toFloat() / 200f).coerceIn(0f, 1f)
        out[F_WICKETS] = (snapshot.wickets.toFloat() / 10f).coerceIn(0f, 1f)
        out[F_OVERS] = (snapshot.overs / 20f).coerceIn(0f, 1f)
        out[F_RUN_RATE] = (snapshot.runRate / 15f).coerceIn(0f, 1f)
        out[F_BALLS_SINCE_WICKET] =
            (snapshot.ballsSinceWicket.toFloat() / 30f).coerceIn(0f, 1f)

        for (i in out.indices) {
            if (!out[i].isFinite()) out[i] = 0f
        }
        return out
    }

    /** Clears ball history so the next frame starts a fresh trajectory. */
    fun reset() {
        previousBallX = 0f
        previousBallY = 0f
        previousBallFound = false
    }

    // ---------------------------------------------------------------- pixels

    private fun readMeter(frame: GameFrame, region: CalRect): MeterReading {
        val left = region.left.coerceAtLeast(0)
        val top = region.top.coerceAtLeast(0)
        val right = region.right.coerceAtMost(frame.width)
        val bottom = region.bottom.coerceAtMost(frame.height)
        val width = right - left
        val height = bottom - top
        if (width <= 0 || height <= 0) return MeterReading.NONE

        var count = 0
        var sumX = 0L
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L

        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) {
                val argb = frame.argbAt(x, y)
                val r = (argb shr 16) and 0xFF
                val g = (argb shr 8) and 0xFF
                val b = argb and 0xFF
                val max = maxOf(r, g, b)
                val min = minOf(r, g, b)
                if (max - min > meterSaturationThreshold) {
                    count++
                    sumX += (x - left).toLong()
                    sumR += r.toLong()
                    sumG += g.toLong()
                    sumB += b.toLong()
                }
                x += pixelStep
            }
            y += pixelStep
        }

        if (count == 0) return MeterReading.NONE
        return MeterReading(
            position = (sumX.toFloat() / count) / width,
            red = (sumR.toFloat() / count) / 255f,
            green = (sumG.toFloat() / count) / 255f,
            blue = (sumB.toFloat() / count) / 255f
        )
    }

    private fun trackBall(frame: GameFrame, region: CalRect): BallPosition {
        val left = region.left.coerceAtLeast(0)
        val top = region.top.coerceAtLeast(0)
        val right = region.right.coerceAtMost(frame.width)
        val bottom = region.bottom.coerceAtMost(frame.height)
        val width = right - left
        val height = bottom - top
        if (width <= 0 || height <= 0) return markBallMissing()

        var bestLuminance = ballLuminanceThreshold
        var bestX = -1
        var bestY = -1

        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) {
                val argb = frame.argbAt(x, y)
                val r = (argb shr 16) and 0xFF
                val g = (argb shr 8) and 0xFF
                val b = argb and 0xFF
                val max = maxOf(r, g, b)
                val min = minOf(r, g, b)
                val luminance = (r * 30 + g * 59 + b * 11) / 100
                if (max - min < ballSaturationLimit && luminance > bestLuminance) {
                    bestLuminance = luminance
                    bestX = x
                    bestY = y
                }
                x += pixelStep
            }
            y += pixelStep
        }

        if (bestX < 0) return markBallMissing()

        val nx = (bestX - left).toFloat() / width
        val ny = (bestY - top).toFloat() / height
        val dx = if (previousBallFound) (nx - previousBallX).coerceIn(-1f, 1f) else 0f
        val dy = if (previousBallFound) (ny - previousBallY).coerceIn(-1f, 1f) else 0f

        previousBallX = nx
        previousBallY = ny
        previousBallFound = true
        return BallPosition(nx, ny, dx, dy, found = true)
    }

    private fun markBallMissing(): BallPosition {
        previousBallFound = false
        return BallPosition.MISSING
    }

    private fun resolveMeterRegion(calibration: CalibrationData): CalRect {
        val configured = calibration.meterRegion
        if (configured.right - configured.left > 0 && configured.bottom - configured.top > 0) {
            return configured
        }
        val aim = calibration.aimRegion
        val fallbackHeight = ((aim.bottom - aim.top) / 5).coerceAtLeast(1)
        return CalRect(aim.left, aim.top, aim.right, aim.top + fallbackHeight)
    }

    private fun clamp01(value: Float): Float = value.coerceIn(0f, 1f)

    private fun clampSymmetric(value: Float): Float = value.coerceIn(-1f, 1f)

    companion object {
        const val FEATURE_COUNT = 16

        /** Index of the normalised meter position inside the state vector. */
        const val F_METER_POSITION = 0

        // Public so REC labelling can rebuild the meter colour from a state vector.
        const val F_METER_RED = 1
        const val F_METER_GREEN = 2
        const val F_METER_BLUE = 3
        private const val F_BALL_X = 4
        private const val F_BALL_Y = 5
        private const val F_BALL_DX = 6
        private const val F_BALL_DY = 7
        private const val F_LAST_SHOT = 8
        private const val F_LAST_RUNS = 9
        private const val F_LAST_WICKET = 10
        private const val F_SCORE = 11
        private const val F_WICKETS = 12
        private const val F_OVERS = 13
        private const val F_RUN_RATE = 14
        private const val F_BALLS_SINCE_WICKET = 15
    }
}
