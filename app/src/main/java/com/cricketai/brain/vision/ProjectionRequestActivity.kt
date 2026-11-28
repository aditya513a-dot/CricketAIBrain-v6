package com.cricketai.brain.vision

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.cricketai.brain.core.AppState
import com.cricketai.brain.core.LogBuffer

/**
 * Transparent, one-shot consent gate for MediaProjection.
 *
 * Android 14+ requires the consent token to come from a visible Activity before a
 * mediaProjection foreground service may call `getMediaProjection()`. This
 * Activity exists only for that dialog: no UI, never in recents, and it finishes
 * as soon as the token (or the cancellation) is delivered.
 *
 * A denied or dismissed consent resets PLAY instead of leaving a badge that
 * pretends a session is running.
 */
class ProjectionRequestActivity : ComponentActivity() {

    private var resultDelivered = false

    private val consentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        resultDelivered = true
        val data = result.data
        val outcome = ProjectionOutcome.from(
            approved = result.resultCode == Activity.RESULT_OK,
            resultCode = result.resultCode,
            hasResultData = data != null
        )
        when (outcome) {
            is ProjectionOutcome.Granted -> {
                // PLAY may have been stopped while the dialog was open: never
                // start a capture session nobody asked for.
                if (data != null && AppState.shared.isActive()) {
                    startVision(outcome.resultCode, data)
                } else {
                    LogBuffer.w(TAG, "consent granted without an active PLAY session; ignored")
                    VisionState.markStopped()
                }
            }

            is ProjectionOutcome.Denied -> {
                LogBuffer.w(TAG, "MediaProjection consent denied: ${outcome.reason}")
                VisionState.markStopped()
                // The status chip must not claim a PLAY session that has no vision.
                AppState.shared.reset()
            }
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A configuration change re-runs onCreate; the launcher already holds the
        // pending request, so asking again would open a second dialog.
        if (savedInstanceState != null) return

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        consentLauncher.launch(manager.createScreenCaptureIntent())
    }

    /**
     * Foreground service first: Android 14+ rejects `getMediaProjection()` unless
     * the mediaProjection foreground service type is already active, so the
     * service upgrades itself to foreground before touching the token.
     */
    private fun startVision(resultCode: Int, resultData: Intent) {
        val intent = Intent(this, VisionEngine::class.java)
            .putExtra(VisionEngine.EXTRA_RESULT_CODE, resultCode)
            .putExtra(VisionEngine.EXTRA_RESULT_DATA, resultData)
        ContextCompat.startForegroundService(this, intent)
        LogBuffer.i(TAG, "MediaProjection consent granted; VisionEngine starting")
    }

    override fun onDestroy() {
        // Back press or task removal never delivers a result: treat it as a denial
        // so PLAY does not stay stuck in a vision-less session.
        if (!resultDelivered && !isChangingConfigurations) {
            LogBuffer.w(TAG, "consent dialog dismissed without a result")
            VisionState.markStopped()
            AppState.shared.reset()
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ProjectionRequest"
    }
}
