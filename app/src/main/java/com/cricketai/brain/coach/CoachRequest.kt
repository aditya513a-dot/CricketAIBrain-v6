package com.cricketai.brain.coach

import com.cricketai.brain.agent.BallOutcome

/**
 * Payload sent to the coach LLM. Text only — score, wickets, overs, last 6 balls.
 * Never contains pixels, frames, weights or screenshots (privacy contract).
 */
data class CoachRequest(
    val score: Int,
    val wickets: Int,
    val overs: Float,
    val lastSix: List<BallOutcome>
)