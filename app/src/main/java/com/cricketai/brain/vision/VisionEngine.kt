package com.cricketai.brain.vision

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import com.cricketai.brain.agent.FrameBus
import com.cricketai.brain.agent.FramePacker
import com.cricketai.brain.core.LogBuffer
import com.cricketai.brain.core.Prefs

/**
 * VisionEngine: Foreground service managing MediaProjection, VirtualDisplay, and ImageReader.
 *
 * Lifecycle (Android 14/15/16, API 34+):
 *  1. [ProjectionRequestActivity] obtains a fresh consent token.
 *  2. This service is started with that token and calls `startForeground()` with
 *     `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION` **before** touching the token.
 *  3. Only then `getMediaProjection(resultCode, data)` is called.
 *
 * R4 throttling stays in [VirtualDisplayThrottle]; cleanup is idempotent because
 * the projection callback and `onDestroy()` can both run.
 */
class VisionEngine : Service() {

    private lateinit var projectionManager: MediaProjectionManager
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var visionThread: HandlerThread? = null
    private var visionHandler: Handler? = null

    /** Guards against double cleanup from the projection callback + onDestroy. */
    private var cleanedUp = false

    private val throttle = VirtualDisplayThrottle()

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            super.onStop()
            LogBuffer.i(TAG, "MediaProjection stopped callback received")
            shutdown()
        }
    }

    override fun onCreate() {
        super.onCreate()
        projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        ensureNotificationChannel()
        visionThread = HandlerThread("VisionThread").apply { start() }
        visionHandler = Handler(visionThread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (mediaProjection != null) {
            // A second start would consume another single-use token and leak the
            // running projection; the caller is expected to guard this too.
            LogBuffer.w(TAG, "capture already running; ignoring duplicate start")
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val resultData = intent?.let { readResultData(it) }
        val outcome = ProjectionOutcome.from(
            approved = resultCode == Activity.RESULT_OK,
            resultCode = resultCode,
            hasResultData = resultData != null
        )

        when (outcome) {
            is ProjectionOutcome.Granted -> {
                if (resultData != null) {
                    startCapture(outcome.resultCode, resultData)
                } else {
                    LogBuffer.e(TAG, "granted result without data; stopping")
                    VisionState.markStopped()
                    stopSelf(startId)
                }
            }

            is ProjectionOutcome.Denied -> {
                LogBuffer.e(TAG, "cannot start capture: ${outcome.reason}")
                VisionState.markStopped()
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "CricketAI Vision", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotification(): Notification =
        Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("CricketAI Vision")
            .setContentText("Screen capture active")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()

    /** Foreground upgrade first, projection token second (Android 14+ order). */
    private fun startCapture(resultCode: Int, resultData: Intent) {
        try {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } catch (e: SecurityException) {
            // Missing consent / permission: never call getMediaProjection after this.
            LogBuffer.e(TAG, "startForeground(mediaProjection) rejected", e)
            VisionState.markStopped()
            stopSelf()
            return
        }

        val projection = try {
            projectionManager.getMediaProjection(resultCode, resultData)
        } catch (t: Throwable) {
            // A consumed or malformed token throws here; a crash would kill the app.
            LogBuffer.e(TAG, "getMediaProjection failed", t)
            null
        }

        if (projection == null) {
            LogBuffer.e(TAG, "getMediaProjection returned null; stopping capture")
            VisionState.markStopped()
            shutdown()
            return
        }

        mediaProjection = projection
        projection.registerCallback(projectionCallback, visionHandler)
        VisionState.markRunning()
        setupVirtualDisplay(resolveDisplaySpec())
    }

    /**
     * Capture size must match the real screen: calibration rects are stored in
     * screen pixels, so a mismatched VirtualDisplay shifts every feature read.
     */
    private fun resolveDisplaySpec(): VisionDisplaySpec {
        val metrics = resources.displayMetrics
        val calibration = CalibrationData.fromPrefs(Prefs.fromContext(this))
        val width = if (metrics.widthPixels > 0) metrics.widthPixels else calibration.screenWidth
        val height = if (metrics.heightPixels > 0) metrics.heightPixels else calibration.screenHeight
        return VisionDisplaySpec.resolve(width, height, metrics.densityDpi)
    }

    private fun setupVirtualDisplay(spec: VisionDisplaySpec) {
        if (!throttle.shouldRecreate(spec.width, spec.height)) return

        val projection = mediaProjection
        if (projection == null) {
            LogBuffer.e(TAG, "no projection available for VirtualDisplay")
            return
        }

        virtualDisplay?.release()
        imageReader?.close()

        imageReader = ImageReader.newInstance(spec.width, spec.height, PixelFormat.RGBA_8888, 2).apply {
            setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage()
                if (image != null) {
                    try {
                        val plane = image.planes[0]
                        val buffer = plane.buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        val frame = FramePacker.pack(
                            width = image.width,
                            height = image.height,
                            rowStride = plane.rowStride,
                            pixelStride = plane.pixelStride,
                            source = bytes,
                            timestampMs = SystemClock.elapsedRealtime()
                        )
                        if (frame != null) {
                            FrameBus.publish(frame)
                        } else {
                            LogBuffer.w(
                                TAG,
                                "dropped malformed frame ${image.width}x${image.height}"
                            )
                        }
                    } catch (e: Exception) {
                        LogBuffer.e(TAG, "error reading image frame: ${e.message}")
                    } finally {
                        image.close()
                    }
                }
            }, visionHandler)
        }

        val display = projection.createVirtualDisplay(
            "CricketAIVirtualDisplay",
            spec.width,
            spec.height,
            spec.densityDpi,
            android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            visionHandler
        )

        if (display == null) {
            LogBuffer.e(TAG, "createVirtualDisplay returned null (${spec.width}x${spec.height})")
            imageReader?.close()
            imageReader = null
            // A projection without a display can never produce frames: release it
            // so the next PLAY can request a fresh consent token.
            shutdown()
            return
        }

        virtualDisplay = display
        LogBuffer.i(
            TAG,
            "VirtualDisplay ready (${spec.width}x${spec.height} @ ${spec.densityDpi}dpi)"
        )
    }

    /** Idempotent teardown: projection, display, reader, thread, notification. */
    @Synchronized
    private fun shutdown() {
        if (cleanedUp) return
        cleanedUp = true

        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null

        mediaProjection?.let { projection ->
            try {
                projection.unregisterCallback(projectionCallback)
            } catch (t: Throwable) {
                LogBuffer.w(TAG, "unregisterCallback failed: ${t.message}")
            }
            try {
                projection.stop()
            } catch (t: Throwable) {
                LogBuffer.w(TAG, "projection.stop failed: ${t.message}")
            }
        }
        mediaProjection = null

        FrameBus.clear()
        VisionState.markStopped()

        visionHandler?.removeCallbacksAndMessages(null)
        visionHandler = null
        visionThread?.quitSafely()
        visionThread = null

        // STOP_FOREGROUND_REMOVE also clears the notification the user sees.
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        LogBuffer.i(TAG, "vision capture stopped and released")
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun readResultData(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }

    companion object {
        private const val TAG = "VisionEngine"
        private const val CHANNEL_ID = "CricketAIChannel"
        private const val NOTIFICATION_ID = 1001

        /** Set by [ProjectionRequestActivity]; the raw consent result code. */
        const val EXTRA_RESULT_CODE = "com.cricketai.brain.extra.RESULT_CODE"

        /** Set by [ProjectionRequestActivity]; the single-use consent token. */
        const val EXTRA_RESULT_DATA = "com.cricketai.brain.extra.RESULT_DATA"
    }
}
