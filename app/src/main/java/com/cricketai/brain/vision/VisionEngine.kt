package com.cricketai.brain.vision

import android.app.Service
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Build
import android.os.SystemClock
import android.graphics.PixelFormat
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.content.Context
import com.cricketai.brain.agent.FrameBus
import com.cricketai.brain.agent.FramePacker
import com.cricketai.brain.core.LogBuffer

/**
 * VisionEngine: Foreground service managing MediaProjection, VirtualDisplay, and ImageReader.
 * Complies with Android 16 (API 36) foreground service type mediaProjection, single VirtualDisplay,
 * R4 throttling via VirtualDisplayThrottle, and clean MediaProjection.Callback unregistering on stop.
 */
class VisionEngine : Service() {

    private lateinit var projectionManager: MediaProjectionManager
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: android.hardware.display.VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var visionThread: HandlerThread? = null
    private var visionHandler: Handler? = null

    private val throttle = VirtualDisplayThrottle()

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            super.onStop()
            LogBuffer.i("VisionEngine", "MediaProjection stopped callback received")
            cleanup()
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
        val resultCode = intent?.getIntExtra("resultCode", -1) ?: -1
        val resultData = intent?.getParcelableExtra<Intent>("resultData")

        if (resultCode == android.app.Activity.RESULT_OK && resultData != null) {
            startForegroundServiceType(resultData)
        } else {
            LogBuffer.e("VisionEngine", "Invalid MediaProjection result intent")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "CricketAI Vision", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun startForegroundServiceType(resultData: Intent) {
        val notification = android.app.Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("CricketAI Vision")
            .setContentText("Screen capture active")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                1001,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(1001, notification)
        }

        mediaProjection = projectionManager.getMediaProjection(android.app.Activity.RESULT_OK, resultData)
        mediaProjection?.registerCallback(projectionCallback, visionHandler)
        setupVirtualDisplay(1080, 2400, 420)
    }

    private fun setupVirtualDisplay(width: Int, height: Int, density: Int) {
        if (!throttle.shouldRecreate(width, height)) return

        virtualDisplay?.release()
        imageReader?.close()

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).apply {
            setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage()
                if (image != null) {
                    try {
                        val planes = image.planes
                        val plane = planes[0]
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
                                "VisionEngine",
                                "Dropped malformed frame ${image.width}x${image.height}"
                            )
                        }
                    } catch (e: Exception) {
                        LogBuffer.e("VisionEngine", "Error reading image frame: ${e.message}")
                    } finally {
                        image.close()
                    }
                }
            }, visionHandler)
        }

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "CricketAIVirtualDisplay",
            width,
            height,
            density,
            android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            visionHandler
        )
        LogBuffer.i("VisionEngine", "VirtualDisplay set up successfully ($width x $height)")
    }

    private fun cleanup() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjection?.unregisterCallback(projectionCallback)
        mediaProjection?.stop()
        mediaProjection = null
        FrameBus.clear()
        visionThread?.quitSafely()
        visionThread = null
        stopSelf()
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private companion object {
        const val CHANNEL_ID = "CricketAIChannel"
    }
}
