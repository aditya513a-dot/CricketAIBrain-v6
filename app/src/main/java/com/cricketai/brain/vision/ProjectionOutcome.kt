package com.cricketai.brain.vision

/**
 * Classification of the MediaProjection consent dialog result.
 *
 * The consent token is single-use on Android 14+, and
 * `MediaProjectionManager.getMediaProjection()` throws when it is handed a
 * cancelled or token-less result. Classifying the result in one pure place keeps
 * that rule out of the Activity and the service, and makes it unit testable.
 */
sealed class ProjectionOutcome {

    /** User approved; [resultCode] plus the data Intent form the capture token. */
    data class Granted(val resultCode: Int) : ProjectionOutcome()

    /** User dismissed the dialog, or the result carried no token. */
    data class Denied(val reason: String) : ProjectionOutcome()

    companion object {
        const val REASON_CANCELLED = "consent dialog cancelled"
        const val REASON_NO_TOKEN = "consent result carried no token"

        /**
         * @param approved true when the result code is `Activity.RESULT_OK`; the
         *   caller maps that so this class stays free of Android constants.
         * @param hasResultData true when the result Intent is non-null.
         */
        fun from(approved: Boolean, resultCode: Int, hasResultData: Boolean): ProjectionOutcome =
            when {
                !approved -> Denied(REASON_CANCELLED)
                !hasResultData -> Denied(REASON_NO_TOKEN)
                else -> Granted(resultCode)
            }
    }
}
