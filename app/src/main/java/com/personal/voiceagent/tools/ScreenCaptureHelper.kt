package com.personal.voiceagent.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Environment
import android.util.Base64
import android.util.Log
import com.personal.voiceagent.service.AssistantAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

data class CapturedScreen(
    val base64Jpeg: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val uiSummary: String
)

class ScreenCaptureHelper(private val context: Context) {

    @Volatile
    private var mediaProjection: MediaProjection? = null

    fun setMediaProjection(projection: MediaProjection?) {
        mediaProjection?.stop()
        mediaProjection = projection
    }

    fun hasMediaProjection(): Boolean = mediaProjection != null

    suspend fun captureScreen(): CapturedScreen? {
        val metrics = context.resources.displayMetrics
        val realWidth = metrics.widthPixels
        val realHeight = metrics.heightPixels
        val a11y = AssistantAccessibilityService.instance

        val bitmap = a11y?.captureScreenshotBitmap()
            ?: captureViaMediaProjection(realWidth, realHeight, metrics.densityDpi)
            ?: return null

        val uiSummary = a11y?.dumpUiHierarchySummary() ?: "Servicio de accesibilidad no conectado."
        val base64Jpeg = withContext(Dispatchers.Default) {
            encodeBitmapToJpegBase64(bitmap)
        }
        bitmap.recycle()

        return CapturedScreen(
            base64Jpeg = base64Jpeg,
            screenWidth = realWidth,
            screenHeight = realHeight,
            uiSummary = uiSummary
        )
    }

    suspend fun recordScreenMp4(durationSeconds: Int = 5): File? = withContext(Dispatchers.IO) {
        val projection = mediaProjection ?: return@withContext null
        val secs = durationSeconds.coerceIn(2, 30)
        val metrics = context.resources.displayMetrics
        // Resolución par segura para H.264 (720p proporcional)
        val rawW = metrics.widthPixels.coerceAtLeast(360)
        val rawH = metrics.heightPixels.coerceAtLeast(640)
        val scale = if (rawW > 720) 720f / rawW else 1f
        val width = ((rawW * scale).toInt() / 2) * 2
        val height = ((rawH * scale).toInt() / 2) * 2

        val moviesDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
            "VoiceAgent"
        ).apply { mkdirs() }
        val outFile = File(moviesDir, "grabacion_${System.currentTimeMillis()}.mp4")

        @Suppress("DEPRECATION")
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            MediaRecorder()
        }

        var virtualDisplay: android.hardware.display.VirtualDisplay? = null
        return@withContext try {
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            recorder.setVideoSize(width, height)
            recorder.setVideoFrameRate(24)
            recorder.setVideoEncodingBitRate(3_000_000)
            recorder.setOutputFile(outFile.absolutePath)
            recorder.prepare()

            virtualDisplay = projection.createVirtualDisplay(
                "VoiceAgentRecorder",
                width,
                height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                recorder.surface,
                null,
                null
            )

            recorder.start()
            delay(secs * 1000L)
            recorder.stop()
            outFile
        } catch (e: Exception) {
            Log.e(TAG, "Error grabando pantalla MP4", e)
            outFile.delete()
            null
        } finally {
            try { virtualDisplay?.release() } catch (_: Exception) {}
            try { recorder.reset() } catch (_: Exception) {}
            try { recorder.release() } catch (_: Exception) {}
        }
    }

    private suspend fun captureViaMediaProjection(
        width: Int,
        height: Int,
        densityDpi: Int
    ): Bitmap? = withContext(Dispatchers.IO) {
        val projection = mediaProjection ?: return@withContext null
        val imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        val virtualDisplay = try {
            projection.createVirtualDisplay(
                "VoiceAgentCapture",
                width,
                height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.surface,
                null,
                null
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error creando VirtualDisplay con MediaProjection", e)
            imageReader.close()
            return@withContext null
        }

        try {
            delay(250L)
            val image = imageReader.acquireLatestImage() ?: return@withContext null
            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * width

                val fullBitmap = Bitmap.createBitmap(
                    width + rowPadding / pixelStride,
                    height,
                    Bitmap.Config.ARGB_8888
                )
                fullBitmap.copyPixelsFromBuffer(buffer)
                val cropped = Bitmap.createBitmap(fullBitmap, 0, 0, width, height)
                fullBitmap.recycle()
                cropped
            } finally {
                image.close()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error capturando frame de MediaProjection", e)
            null
        } finally {
            virtualDisplay.release()
            imageReader.close()
        }
    }

    private fun encodeBitmapToJpegBase64(source: Bitmap): String {
        val maxWidth = 720
        val scaled = if (source.width > maxWidth) {
            val ratio = maxWidth.toFloat() / source.width.toFloat()
            val targetHeight = (source.height * ratio).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(source, maxWidth, targetHeight, true)
        } else {
            source
        }

        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 60, out)
        if (scaled !== source) scaled.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun release() {
        mediaProjection?.stop()
        mediaProjection = null
    }

    companion object {
        private const val TAG = "ScreenCaptureHelper"
    }
}
