package com.cricketai.brain.coach

import com.cricketai.brain.agent.BallOutcome

/**
 * Builds the compact text-only prompt for the coach LLM. Pure Kotlin, no
 * Android types, no image data — only score, wickets, overs and the last 6 balls.
 */
object PromptBuilder {

    fun build(request: CoachRequest): String {
        val sb = StringBuilder()
        sb.append("T20 match. Score: ${request.score}/${request.wickets} in ${request.overs} overs.\n")
        sb.append("Last 6 balls (shot code -> runs, W=wicket, timing error in ms):\n")
        val balls: List<BallOutcome> = request.lastSix.takeLast(6)
        for (i in 0 until 6) {
            val b = balls.getOrNull(i)
            if (b != null) {
                sb.append("ball ${i + 1}: ${b.shot} -> ${b.runs} (${b.timingErrorMs} ms)\n")
            } else {
                sb.append("ball ${i + 1}: - -> 0 (0 ms)\n")
            }
        }
        sb.append("\nReply ONLY as JSON, no prose, no markdown:\n")
        sb.append(
            "{\"timing_offset_ms\": <int>, \"aggression\": <double>, " +
                "\"shot_bias\": {\"2\":<w>,\"3\":<w>,\"4\":<w>,\"5\":<w>,\"6\":<w>,\"7\":<w>,\"8\":<w>,\"9\":<w>}}"
        )
        return sb.toString()
    }
}