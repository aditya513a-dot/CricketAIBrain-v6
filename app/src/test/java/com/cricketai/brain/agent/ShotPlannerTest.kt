package com.cricketai.brain.agent

import com.cricketai.brain.brain.ReflexBrain
import com.cricketai.brain.brain.StrategyConfig
import com.cricketai.brain.vision.CalRect
import com.cricketai.brain.vision.CalibrationData
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class ShotPlannerTest {

    private fun calibration() = CalibrationData(
        screenWidth = 100,
        screenHeight = 200,
        aimRegion = CalRect(0, 0, 100, 200),
        scoreRegion = CalRect(0, 0, 10, 10),
        wicketRegion = CalRect(90, 190, 100, 200)
    )

    private fun state() = FloatArray(ReflexBrain.INPUT_SIZE) { 0.5f }

    private fun planner(brain: ReflexBrain = ReflexBrain(null, 42L)) =
        ShotPlanner(brain, calibration(), Random(7L), epsilon = 0.0)

    @Test
    fun rawProbsAreTheUnbiasedPolicyOutput() {
        val brain = ReflexBrain(null, 42L)
        val expected = brain.policy(state())
        val decision = planner(brain).decide(state(), StrategyConfig.Strategy.DEFAULT)

        assertArrayEquals(expected, decision.rawProbs, 1e-6f)
    }

    @Test
    fun biasedProbabilitiesSumToOne() {
        val decision = planner().decide(state(), StrategyConfig.Strategy.DEFAULT)
        val biased = StrategyConfig.Strategy.DEFAULT.applyBias(decision.rawProbs)

        assertEquals(1.0, biased.sum().toDouble(), 1e-5)
    }

    @Test
    fun zeroBiasShotIsNeverSelected() {
        val bias = (2..9).associateWith { shot -> if (shot == 2) 0.0 else 1.0 }
        val strategy = StrategyConfig.Strategy(shotBias = bias)
        val planner = planner()

        repeat(500) {
            assertTrue(
                "shot 2 has zero bias and must never be selected",
                planner.decide(state(), strategy).shot != 2
            )
        }
    }

    @Test
    fun timingOffsetIsAppliedAndClamped() {
        val planner = planner()
        assertEquals(50L, planner.decide(state(), StrategyConfig.Strategy.DEFAULT).tapDurationMs)
        assertEquals(100L, planner.decide(state(), StrategyConfig.Strategy(timingOffsetMs = 50)).tapDurationMs)
        assertEquals(20L, planner.decide(state(), StrategyConfig.Strategy(timingOffsetMs = -50)).tapDurationMs)
        assertEquals(20L, planner.decide(state(), StrategyConfig.Strategy(timingOffsetMs = -999)).tapDurationMs)
        assertEquals(200L, planner.decide(state(), StrategyConfig.Strategy(timingOffsetMs = 999)).tapDurationMs)
    }

    @Test
    fun aimTapUsesTheRegionCentre() {
        val decision = planner().decide(state(), StrategyConfig.Strategy.DEFAULT)
        assertEquals(50f, decision.aimX, 1e-4f)
        assertEquals(100f, decision.aimY, 1e-4f)
    }

    @Test
    fun shotCodeMatchesTheSelectedActionIndex() {
        val decision = planner().decide(state(), StrategyConfig.Strategy.DEFAULT)
        assertEquals(ReflexBrain.ACTIONS[decision.actionIndex], decision.shot)
    }

    @Test
    fun layoutPointsAreInsideTheAimRegionAndDistinct() {
        val aim = CalRect(0, 0, 100, 200)
        val points = ReflexBrain.ACTIONS.map { shot -> ShotLayout.point(shot, aim) }

        for (point in points) {
            assertTrue("x out of region: ${point.x}", point.x >= aim.left && point.x <= aim.right)
            assertTrue("y out of region: ${point.y}", point.y >= aim.top && point.y <= aim.bottom)
        }
        assertEquals(ReflexBrain.ACTIONS.size, points.toSet().size)
    }

    @Test
    fun tinyAimRegionFallsBackToTheCentre() {
        val point = ShotLayout.point(shot = 2, aim = CalRect(0, 0, 10, 10))
        assertEquals(5f, point.x, 1e-4f)
        assertEquals(5f, point.y, 1e-4f)
    }

    @Test
    fun decideDeliveryMapsAggressionOntoPhysicalButtons() {
        val planner = planner()
        val aggressive = planner.decideDelivery(state(), StrategyConfig.Strategy(aggression = 0.8))
        assertEquals(3, aggressive.shot) // BTN_B -> Yorker
        val calm = planner.decideDelivery(state(), StrategyConfig.Strategy(aggression = 0.1))
        assertEquals(5, calm.shot) // BTN_Y -> Short
    }

    @Test
    fun decideDeliveryUsesTheCalibratedStickAndButton() {
        val calibrated = CalibrationData(
            screenWidth = 100,
            screenHeight = 200,
            aimRegion = CalRect(0, 0, 100, 200),
            scoreRegion = CalRect(0, 0, 10, 10),
            wicketRegion = CalRect(90, 190, 100, 200),
            buttonB = CalRect(30, 30, 40, 40),
            aimStick = CalRect(90, 90, 91, 91)
        )
        val plannerCalibrated = ShotPlanner(ReflexBrain(null, 42L), calibrated, Random(7L), epsilon = 0.0)
        val decision = plannerCalibrated.decideDelivery(state(), StrategyConfig.Strategy(aggression = 0.9))

        assertEquals(3, decision.shot)
        assertEquals(35f, decision.shotX, 1e-4f)
        assertEquals(35f, decision.shotY, 1e-4f)
        assertEquals(90f, decision.aimX, 1e-4f)
        assertEquals(90f, decision.aimY, 1e-4f)
    }
}
