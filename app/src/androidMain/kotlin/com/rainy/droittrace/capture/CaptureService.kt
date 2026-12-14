package com.rainy.droittrace.capture

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.rainy.droittrace.MainActivity
import com.rainy.droittrace.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CaptureService : Service() {
    companion object {
        private const val TAG = "DroidTraceService"
        const val ACTION_START = "com.rainy.droittrace.action.START"
        const val ACTION_STOP = "com.rainy.droittrace.action.STOP"
        private const val CHANNEL_ID = "droittrace_capture"
        private const val NOTIFICATION_ID = 1001

        val state = MutableStateFlow(CaptureState())

        fun start(context: Context, resultCode: Int, resultData: Intent?, options: CaptureOptions) {
            val intent = Intent(context, CaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_OPTIONS, options.toBundle())
                putExtra(EXTRA_RESULT_CODE, resultCode)
                if (resultData != null) putExtra(EXTRA_RESULT_DATA, resultData)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, CaptureService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var screenRecorder: ScreenRecorder? = null
    private var collector: LogCollector? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var tickerJob: Job? = null
    private var startJob: Job? = null
    private var active = false
    @Volatile
    private var stopping = false
    private var workDir: File? = null
    private var zipFile: File? = null
    private var sessionOptions = CaptureOptions()
    private var sessionStartedAt = 0L
    private var sessionTimestamp = ""
    private var rootAvailable = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> handleStop()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun handleStart(intent: Intent) {
        if (active) return
        val options = CaptureOptions.fromIntent(intent)
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        active = true
        stopping = false
        sessionOptions = options
        sessionStartedAt = System.currentTimeMillis()
        sessionTimestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        state.value = CaptureState(
            running = true,
            phase = "正在准备",
            detail = "",
            startedAt = sessionStartedAt,
        )

        startForegroundCompat("正在准备", "正在初始化日志采集")

        if (options.screenRecord && resultData == null) {
            failCapture("没有获得屏幕录制授权")
            return
        }

        startJob = serviceScope.launch {
            try {
                val directory = File(filesDir, "captures/work_$sessionTimestamp")
                directory.mkdirs()
                workDir = directory
                zipFile = File(filesDir, "captures/DroidTrace_$sessionTimestamp.zip")
                acquireWakeLock()

                rootAvailable = RootShell.isRootAvailable(force = true)
                if (stopping) return@launch
                val logCollector = LogCollector(this@CaptureService, directory, options, rootAvailable)
                collector = logCollector

                if (options.screenRecord && resultData != null) {
                    state.value = state.value.copy(phase = "正在启动录屏", detail = "请勿离开屏幕")
                    val recorder = ScreenRecorder(this@CaptureService) {
                        if (!stopping) requestStop()
                    }
                    recorder.start(
                        resultCode = resultCode,
                        resultData = resultData,
                        output = File(directory, "screen/recording.mp4"),
                        options = options,
                    )
                    screenRecorder = recorder
                }

                logCollector.startContinuousLogs()
                logCollector.collectStartMetadata(sessionStartedAt)
                if (stopping) return@launch
                state.value = state.value.copy(phase = "正在记录", detail = "可以切换到目标应用复现问题了")
                startTicker(directory)
                updateNotification("正在记录", "返回 DroidTrace 或点击通知可停止并打包")
            } catch (t: Throwable) {
                Log.e(TAG, "start capture failed", t)
                failCapture("启动失败: ${t.message}")
            }
        }
    }

    private fun handleStop() {
        if (!active || stopping) return
        requestStop()
    }

    private fun requestStop() {
        if (!active || stopping) return
        stopping = true
        tickerJob?.cancel()
        serviceScope.launch {
            startJob?.join()
            if (active) finishCapture()
        }
    }

    private suspend fun finishCapture() = withContext(Dispatchers.IO) {
        val directory = workDir
        val archive = zipFile
        val logCollector = collector
        try {
            state.value = state.value.copy(phase = "正在停止录屏", detail = "")
            updateNotification("正在停止录屏", "正在保存录屏文件…")
            runCatching { screenRecorder?.stop() }
            screenRecorder = null

            state.value = state.value.copy(phase = "正在采集系统快照", detail = "导出 dumpsys 与进程信息")
            logCollector?.collectEndSnapshot { detail ->
                state.value = state.value.copy(detail = detail)
                updateNotification("正在采集系统快照", detail)
            }
            logCollector?.stopContinuousLogs()

            if (directory == null || archive == null) {
                throw IllegalStateException("会话目录不存在")
            }

            state.value = state.value.copy(phase = "正在打包", detail = "生成 ZIP")
            updateNotification("正在打包", "正在压缩所有日志与录屏")
            val finishedAt = System.currentTimeMillis()
            val recording = File(directory, "screen/recording.mp4").takeIf { it.exists() }
            DeviceInfo.writeSessionJson(
                file = File(directory, "meta/session.json"),
                options = sessionOptions,
                rootAvailable = rootAvailable,
                startedAt = sessionStartedAt,
                finishedAt = finishedAt,
                appVersion = appVersionName(),
                recordingFile = recording,
            )
            val filesBeforeSummary = directory.walkTopDown()
                .filter { it.isFile }
                .filterNot { it.relativeTo(directory).invariantSeparatorsPath.startsWith(".scripts/") }
                .toList()
            File(directory, "summary.txt").writeText(
                DeviceInfo.summary(
                    context = this@CaptureService,
                    options = sessionOptions,
                    rootAvailable = rootAvailable,
                    startedAt = sessionStartedAt,
                    finishedAt = finishedAt,
                    files = filesBeforeSummary,
                    sessionDir = directory,
                    recordingFile = recording,
                ),
            )

            archive.parentFile?.mkdirs()
            val result = ZipBuilder.zip(directory, archive)
            directory.deleteRecursively()

            state.value = CaptureState(
                running = false,
                phase = "已完成",
                detail = "",
                startedAt = sessionStartedAt,
                lastZipPath = result.absolutePath,
                lastZipSize = result.length(),
            )
            updateNotification("已完成", "点击打开 DroidTrace 查看并分享", ongoing = false)
            finishForeground()
        } catch (t: Throwable) {
            Log.e(TAG, "finish capture failed", t)
            failCapture("打包失败: ${t.message}")
        }
    }

    private fun failCapture(message: String) {
        runCatching { screenRecorder?.stop() }
        screenRecorder = null
        runCatching { collector?.stopContinuousLogs() }
        releaseWakeLock()
        tickerJob?.cancel()
        state.value = CaptureState(
            running = false,
            phase = "失败",
            error = message,
            lastZipPath = state.value.lastZipPath,
            lastZipSize = state.value.lastZipSize,
        )
        updateNotification("抓取失败", message, ongoing = false)
        finishForeground()
    }

    private fun finishForeground() {
        active = false
        releaseWakeLock()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "DroidTrace:Capture",
        ).apply {
            setReferenceCounted(false)
            acquire(3 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    private fun startTicker(directory: File) {
        tickerJob?.cancel()
        tickerJob = serviceScope.launch {
            while (isActive) {
                delay(2000)
                val elapsed = (System.currentTimeMillis() - sessionStartedAt) / 1000
                val size = directory.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                updateNotification(
                    "正在记录 ${formatElapsed(elapsed)}",
                    "已采集 ${DeviceInfo.formatBytes(size)} · 点击通知停止",
                )
            }
        }
    }

    private fun formatElapsed(seconds: Long): String {
        val hours = seconds / 3600
        val minutes = seconds % 3600 / 60
        val secs = seconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, secs)
        }
    }

    private fun appVersionName(): String {
        return try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
        } catch (_: Throwable) {
            "unknown"
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "日志抓取",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "显示日志抓取与屏幕录制状态"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun startForegroundCompat(title: String, text: String) {
        val notification = buildNotification(title, text, ongoing = true)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (sessionOptions.screenRecord) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun updateNotification(title: String, text: String, ongoing: Boolean = true) {
        runCatching {
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, buildNotification(title, text, ongoing))
        }
    }

    private fun buildNotification(title: String, text: String, ongoing: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, CaptureService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("DroidTrace · $title")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (ongoing) {
            builder.addAction(0, "停止并打包", stopIntent)
        }
        return builder.build()
    }

    override fun onDestroy() {
        if (active && !stopping) {
            runCatching { screenRecorder?.stop() }
            runCatching { collector?.stopContinuousLogs() }
        }
        releaseWakeLock()
        tickerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }
}
