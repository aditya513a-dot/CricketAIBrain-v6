package com.cricketai.brain.vision

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Build
import android.graphics.PixelFormat
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.content.Context
import android.view.Surface
import com.cricketai.brain.core.LogBuffer
import java.util.concurrent.atomic.AtomicReference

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
    private val latestFrameRef = AtomicReference<ByteArray?>()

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

    private fun startForegroundServiceType(resultData: Intent) {
        val notification = android.app.Notification.Builder(this, "CricketAIChannel")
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
                        val buffer = planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        latestFrameRef.set(bytes)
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
        visionThread?.quitSafely()
        visionThread = null
        stopSelf()
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
