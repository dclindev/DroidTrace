package com.rainy.droittrace.capture

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object DeviceInfo {
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    fun toJson(context: Context, rootAvailable: Boolean, selinux: String): JSONObject {
        val json = JSONObject()
        json.put("captured_at", timeFormat.format(Date()))
        json.put("manufacturer", Build.MANUFACTURER)
        json.put("brand", Build.BRAND)
        json.put("model", Build.MODEL)
        json.put("device", Build.DEVICE)
        json.put("product", Build.PRODUCT)
        json.put("board", Build.BOARD)
        json.put("hardware", Build.HARDWARE)
        json.put("fingerprint", Build.FINGERPRINT)
        json.put("build_id", Build.ID)
        json.put("display", Build.DISPLAY)
        json.put("build_type", Build.TYPE)
        json.put("build_tags", Build.TAGS)
        json.put("android_release", Build.VERSION.RELEASE)
        json.put("sdk", Build.VERSION.SDK_INT)
        json.put("security_patch", Build.VERSION.SECURITY_PATCH)
        json.put("kernel", System.getProperty("os.version") ?: "")
        json.put("bootloader", Build.BOOTLOADER)
        json.put("abis", JSONArray(Build.SUPPORTED_ABIS.toList()))
        json.put("locale", Locale.getDefault().toLanguageTag())
        json.put("timezone", TimeZone.getDefault().id)
        json.put("uptime_ms", SystemClock.elapsedRealtime())
        json.put("root_available", rootAvailable)
        json.put("selinux", selinux)

        val metrics = context.resources.displayMetrics
        json.put(
            "display",
            JSONObject()
                .put("width_px", metrics.widthPixels)
                .put("height_px", metrics.heightPixels)
                .put("density_dpi", metrics.densityDpi)
                .put("density", metrics.density.toString()),
        )

        val battery = readBattery(context)
        if (battery != null) json.put("battery", battery)

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val memory = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(memory)
        json.put(
            "memory",
            JSONObject()
                .put("total_bytes", memory.totalMem)
                .put("available_bytes", memory.availMem)
                .put("low_memory", memory.lowMemory)
                .put("threshold_bytes", memory.threshold),
        )

        val statFs = StatFs(context.filesDir.absolutePath)
        json.put(
            "storage",
            JSONObject()
                .put("total_bytes", statFs.blockCountLong * statFs.blockSizeLong)
                .put("available_bytes", statFs.availableBlocksLong * statFs.blockSizeLong),
        )
        return json
    }

    private fun readBattery(context: Context): JSONObject? {
        return try {
            val intent = context.registerReceiver(
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ) ?: return null
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val percent = if (level >= 0 && scale > 0) level * 100 / scale else -1
            JSONObject()
                .put("level_percent", percent)
                .put("status", intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1))
                .put("health", intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1))
                .put("plugged", intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1))
                .put("voltage_mv", intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1))
                .put("temperature_c", intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) / 10.0)
        } catch (_: Throwable) {
            null
        }
    }

    fun summary(
        context: Context,
        options: CaptureOptions,
        rootAvailable: Boolean,
        startedAt: Long,
        finishedAt: Long,
        files: List<File>,
        sessionDir: File,
        recordingFile: File?,
    ): String {
        val durationSec = ((finishedAt - startedAt) / 1000).coerceAtLeast(0)
        val builder = StringBuilder()
        builder.appendLine("DroidTrace 日志包")
        builder.appendLine("==============================")
        builder.appendLine("生成时间: ${timeFormat.format(Date(finishedAt))}")
        builder.appendLine("设备: ${Build.MANUFACTURER} ${Build.BRAND} ${Build.MODEL}")
        builder.appendLine("系统: Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        builder.appendLine("指纹: ${Build.FINGERPRINT}")
        builder.appendLine("Root: ${if (rootAvailable) "已授权" else "未授权（采集能力受限）"}")
        builder.appendLine("采集时长: ${formatDuration(durationSec)}")
        builder.appendLine()
        builder.appendLine("采集内容:")
        builder.appendLine("- Logcat 全缓冲区: ${yesNo(options.logcat)}")
        builder.appendLine("- Dmesg 内核日志: ${yesNo(options.dmesg)}")
        builder.appendLine("- 完整 Dumpsys: ${yesNo(options.dumpsys)}")
        builder.appendLine("- 系统快照: ${yesNo(options.systemSnapshot)}")
        builder.appendLine("- ANR / Tombstone: ${yesNo(options.anrTombstones)}")
        builder.appendLine("- Dropbox: ${yesNo(options.dropbox)}")
        builder.appendLine("- 屏幕录制: ${yesNo(options.screenRecord && recordingFile?.exists() == true)}")
        builder.appendLine("- 录音: ${yesNo(options.audio)}")
        builder.appendLine()
        builder.appendLine("文件清单:")
        files.forEach { file ->
            val path = file.relativeTo(sessionDir).invariantSeparatorsPath
            builder.appendLine("- $path (${formatBytes(file.length())})")
        }
        return builder.toString()
    }

    fun writeSessionJson(
        file: File,
        options: CaptureOptions,
        rootAvailable: Boolean,
        startedAt: Long,
        finishedAt: Long,
        appVersion: String,
        recordingFile: File?,
    ) {
        file.parentFile?.mkdirs()
        val json = JSONObject()
            .put("app_version", appVersion)
            .put("started_at", timeFormat.format(Date(startedAt)))
            .put("finished_at", timeFormat.format(Date(finishedAt)))
            .put("duration_seconds", (finishedAt - startedAt) / 1000)
            .put("root_available", rootAvailable)
            .put(
                "options",
                JSONObject()
                    .put("logcat", options.logcat)
                    .put("dmesg", options.dmesg)
                    .put("dumpsys", options.dumpsys)
                    .put("system_snapshot", options.systemSnapshot)
                    .put("anr_tombstones", options.anrTombstones)
                    .put("dropbox", options.dropbox)
                    .put("screen_record", options.screenRecord)
                    .put("audio", options.audio)
                    .put("bitrate_mbps", options.bitrateMbps),
            )
            .put("recording_file", recordingFile?.name ?: JSONObject.NULL)
        file.writeText(json.toString(2))
    }

    private fun yesNo(value: Boolean) = if (value) "是" else "否"

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.2f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    private fun formatDuration(seconds: Long): String {
        val h = seconds / 3600
        val m = seconds % 3600 / 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.US, "%d小时%02d分%02d秒", h, m, s)
        else String.format(Locale.US, "%02d分%02d秒", m, s)
    }
}
