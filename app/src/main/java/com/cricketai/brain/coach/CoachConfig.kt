package com.cricketai.brain.coach

/**
 * Provider-agnostic constants for the coach LLM. Keep the URL and model name
 * here so swapping providers (Gemini Flash / GPT-4o-mini class) is a one-line
 * change. The request/response body shape is handled by [CoachAgent].
 */
object CoachConfig {
    const val ENDPOINT_URL = "https://api.openai.com/v1/chat/completions"
    const val MODEL_NAME = "gpt-4o-mini"
    const val CONNECT_TIMEOUT_MS = 3000
    const val READ_TIMEOUT_MS = 5000
}