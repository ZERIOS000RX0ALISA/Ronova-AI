package com.example.overlay

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.view.Display
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer

/**
 * Ephemeral Foreground Service (`foregroundServiceType="mediaProjection"`) started strictly AFTER
 * obtaining MediaProjection consent to capture a single frame cleanly and tear down immediately
 * to keep RAM and battery overhead near zero.
 */
class ScreenCaptureOneShotService : Service() {

    private var workerThread: HandlerThread? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var projection: MediaProjection? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val code = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_RESULT_DATA)

        if (code != Activity.RESULT_OK || data == null) {
            completePending(null)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        ensureForegroundProjectionNotification()
        captureFrame(code, data, startId)
        return START_NOT_STICKY
    }

    private fun ensureForegroundProjectionNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Ronova Screen Capture",
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
            }
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Capturing screen snippet")
            .setContentText("Processing on-device...")
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun captureFrame(code: Int, data: Intent, startId: Int) {
        val thread = HandlerThread("ronova_screen_capture").apply { start() }
        workerThread = thread
        val handler = Handler(thread.looper)

        val dm = getSystemService(DisplayManager::class.java)
        val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        val metrics = resources.displayMetrics
        val width = (metrics.widthPixels).coerceAtLeast(360)
        val height = (metrics.heightPixels).coerceAtLeast(640)
        val density = metrics.densityDpi.coerceAtLeast(160)

        handler.post {
            try {
                val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
                val mediaProjection = mgr?.getMediaProjection(code, data)
                if (mediaProjection == null) {
                    completePending(null)
                    cleanupAndStop(startId)
                    return@post
                }
                projection = mediaProjection
                val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
                imageReader = reader

                var handled = false
                reader.setOnImageAvailableListener({ r ->
                    if (handled) return@setOnImageAvailableListener
                    val image = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                    handled = true
                    val bitmap = runCatching {
                        val plane = image.planes[0]
                        val buffer: ByteBuffer = plane.buffer
                        val pixelStride = plane.pixelStride
                        val rowStride = plane.rowStride
                        val rowPadding = rowStride - pixelStride * width
                        val temp = Bitmap.createBitmap(
                            width + rowPadding / pixelStride,
                            height,
                            Bitmap.Config.ARGB_8888
                        )
                        temp.copyPixelsFromBuffer(buffer)
                        val cropped = Bitmap.createBitmap(temp, 0, 0, width, height)
                        if (cropped !== temp) temp.recycle()
                        cropped
                    }.getOrNull()
                    image.close()
                    completePending(bitmap)
                    cleanupAndStop(startId)
                }, handler)

                virtualDisplay = mediaProjection.createVirtualDisplay(
                    "RonovaScreenCapture",
                    display?.mode?.physicalWidth ?: width,
                    display?.mode?.physicalHeight ?: height,
                    density,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.surface,
                    null,
                    handler
                )

                handler.postDelayed({
                    if (!handled) {
                        handled = true
                        completePending(null)
                        cleanupAndStop(startId)
                    }
                }, 2_500L)
            } catch (_: Throwable) {
                completePending(null)
                cleanupAndStop(startId)
            }
        }
    }

    private fun cleanupAndStop(startId: Int) {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { projection?.stop() }
        projection = null
        runCatching { workerThread?.quitSafely() }
        workerThread = null
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf(startId)
    }

    override fun onDestroy() {
        runCatching { virtualDisplay?.release() }
        runCatching { imageReader?.close() }
        runCatching { projection?.stop() }
        runCatching { workerThread?.quitSafely() }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "ronova_screen_capture_channel"
        private const val NOTIFICATION_ID = 3902
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"

        @Volatile
        private var pendingCapture: CompletableDeferred<Bitmap?>? = null

        private fun completePending(bitmap: Bitmap?) {
            pendingCapture?.complete(bitmap)
            pendingCapture = null
        }

        suspend fun captureSingleBitmap(
            context: Context,
            resultCode: Int,
            resultData: Intent
        ): Bitmap? {
            val appCtx = context.applicationContext
            val deferred = CompletableDeferred<Bitmap?>()
            pendingCapture?.cancel()
            pendingCapture = deferred

            val intent = Intent(appCtx, ScreenCaptureOneShotService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
            }
            ContextCompat.startForegroundService(appCtx, intent)
            return withTimeoutOrNull(5_000L) {
                deferred.await()
            }.also {
                if (it == null) pendingCapture = null
            }
        }
    }
}
