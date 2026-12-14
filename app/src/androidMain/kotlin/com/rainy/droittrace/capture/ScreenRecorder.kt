package com.rainy.droittrace.capture

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.File

class ScreenRecorder(
    private val context: Context,
    private val onProjectionStopped: () -> Unit,
) {
    private var mediaRecorder: MediaRecorder? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var projection: MediaProjection? = null
    private var callback: MediaProjection.Callback? = null
    private var stopping = false
    var outputFile: File? = null
        private set

    fun start(resultCode: Int, resultData: Intent, output: File, options: CaptureOptions) {
        outputFile = output
        output.parentFile?.mkdirs()
        try {
            val projectionManager = context.getSystemService(MediaProjectionManager::class.java)
            val mediaProjection = projectionManager.getMediaProjection(resultCode, resultData)
                ?: error("无法获取 MediaProjection")
            projection = mediaProjection

            val projectionCallback = object : MediaProjection.Callback() {
                override fun onStop() {
                    if (!stopping) onProjectionStopped()
                }
            }
            callback = projectionCallback
            mediaProjection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))

            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mediaRecorder = recorder

            val metrics = realDisplayMetrics()
            var width = metrics.widthPixels
            var height = metrics.heightPixels
            val maxLongSide = 1920
            val longSide = maxOf(width, height)
            if (longSide > maxLongSide) {
                val scale = maxLongSide.toFloat() / longSide
                width = (width * scale).toInt()
                height = (height * scale).toInt()
            }
            width = (width / 2) * 2
            height = (height / 2) * 2

            if (options.audio) {
                recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            }
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            recorder.setVideoSize(width, height)
            recorder.setVideoFrameRate(30)
            recorder.setVideoEncodingBitRate(options.bitrateMbps * 1_000_000)
            if (options.audio) {
                recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                recorder.setAudioEncodingBitRate(128_000)
                recorder.setAudioSamplingRate(44_100)
                recorder.setAudioChannels(1)
            }
            recorder.setOutputFile(output.absolutePath)
            recorder.prepare()

            virtualDisplay = mediaProjection.createVirtualDisplay(
                "DroidTraceScreen",
                width,
                height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                recorder.surface,
                null,
                null,
            )
            recorder.start()
        } catch (t: Throwable) {
            stop()
            throw t
        }
    }

    @Suppress("DEPRECATION")
    private fun realDisplayMetrics(): DisplayMetrics {
        val metrics = DisplayMetrics()
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager.defaultDisplay.getRealMetrics(metrics)
        return metrics
    }

    fun stop() {
        stopping = true
        try {
            mediaRecorder?.stop()
        } catch (_: Throwable) {
            // Recording shorter than ~1s can throw; keep the file if it has content.
        }
        runCatching { mediaRecorder?.reset() }
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { callback?.let { projection?.unregisterCallback(it) } }
        runCatching { projection?.stop() }
        projection = null
        callback = null

        val file = outputFile
        if (file != null && file.length() <= 0L) {
            file.delete()
        }
    }
}
