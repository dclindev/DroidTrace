package com.rainy.droittrace.capture

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Collects everything that is not a live stream: metadata, one-shot dumps and crash files.
 * Live logcat/dmesg streams are managed separately so they keep running while the user
 * reproduces the problem.
 */
class LogCollector(
    private val context: Context,
    private val sessionDir: File,
    private val options: CaptureOptions,
    private val rootAvailable: Boolean,
) {
    private val logsDir = File(sessionDir, "logs")
    private val systemDir = File(sessionDir, "system")
    private val metaDir = File(sessionDir, "meta")
    private val crashDir = File(sessionDir, "crash")
    private val scriptsDir = File(sessionDir, ".scripts")
    private val streams = mutableListOf<StreamingProcess>()

    fun collectStartMetadata(startedAt: Long) {
        metaDir.mkdirs()
        val selinux = if (rootAvailable) {
            RootShell.run("getenforce", timeoutSeconds = 8, useRoot = true).output.trim()
        } else {
            "unknown (no root)"
        }
        DeviceInfo.toJson(context, rootAvailable, selinux).let { device ->
            File(metaDir, "device.json").writeText(device.toString(2))
        }
        File(metaDir, "options.json").writeText(optionsToJson().toString(2))
        File(metaDir, "started_at.txt").writeText("$startedAt\n")

        // Capture what was already in the log buffer before the session started. This is
        // often where the crash that made the user open DroidTrace actually lives.
        if (options.logcat) {
            RootShell.execToFile(
                command = "logcat -b all -v threadtime -d",
                outputFile = File(logsDir, "logcat_presession.txt"),
                timeoutSeconds = 90,
                useRoot = rootAvailable,
            )
        }
        if (options.dmesg) {
            RootShell.execToFile(
                command = "dmesg",
                outputFile = File(logsDir, "dmesg_boot.txt"),
                timeoutSeconds = 45,
                useRoot = rootAvailable,
            )
        }
    }

    fun startContinuousLogs() {
        if (options.logcat) {
            logsDir.mkdirs()
            // Give logcat a larger ring buffer when root allows it, so a long session
            // does not lose early lines before the user stops the capture.
            RootShell.run("logcat -G 16M", timeoutSeconds = 10, useRoot = rootAvailable)
            RootShell.startStreaming(
                command = "logcat -b all -v threadtime",
                scriptFile = File(scriptsDir, "logcat.sh"),
                pidFile = File(scriptsDir, "logcat.pid"),
                logFile = File(logsDir, "logcat.txt"),
                useRoot = rootAvailable,
            )?.let { streams += it }
        }
        if (options.dmesg && rootAvailable) {
            logsDir.mkdirs()
            RootShell.startStreaming(
                command = "dmesg -w",
                scriptFile = File(scriptsDir, "dmesg.sh"),
                pidFile = File(scriptsDir, "dmesg.pid"),
                logFile = File(logsDir, "dmesg_live.txt"),
                useRoot = true,
            )?.let { streams += it }
        }
    }

    fun stopContinuousLogs() {
        streams.reversed().forEach { stream ->
            runCatching { stream.stop() }
        }
        streams.clear()
    }

    fun collectEndSnapshot(onProgress: (String) -> Unit = {}) {
        if (options.systemSnapshot) {
            onProgress("采集系统属性与进程快照")
            collectSystemSnapshot()
        }
        if (options.dumpsys) {
            onProgress("导出完整 Dumpsys")
            RootShell.execToFile(
                command = "dumpsys",
                outputFile = File(logsDir, "dumpsys.txt"),
                timeoutSeconds = 300,
                useRoot = rootAvailable,
            )
        }
        if (options.logcat) {
            onProgress("导出最终 Logcat 缓冲区")
            RootShell.execToFile(
                command = "logcat -b all -v threadtime -d",
                outputFile = File(logsDir, "logcat_final.txt"),
                timeoutSeconds = 90,
                useRoot = rootAvailable,
            )
        }
        if (options.dmesg) {
            onProgress("导出 Dmesg 内核日志")
            RootShell.execToFile(
                command = "dmesg",
                outputFile = File(logsDir, "dmesg.txt"),
                timeoutSeconds = 60,
                useRoot = rootAvailable,
            )
        }
        if (rootAvailable && (options.anrTombstones || options.dropbox)) {
            onProgress("复制崩溃现场")
            copyCrashArtifacts()
        }
        writeSnapshotManifest()
    }

    private fun collectSystemSnapshot() {
        systemDir.mkdirs()
        val root = rootAvailable

        exec("getprop", "getprop.txt", 30, root)
        exec("ps -A", "ps.txt", 30, root)
        exec("top -b -n 1", "top.txt", 30, root)
        exec("df -h", "df.txt", 20, root)
        exec("mount", "mount.txt", 20, root)
        exec("cat /proc/meminfo", "proc_meminfo.txt", 20, root)
        exec("cat /proc/cpuinfo", "proc_cpuinfo.txt", 20, root)
        exec("cat /proc/loadavg", "proc_loadavg.txt", 20, root)
        exec("cat /proc/vmstat", "proc_vmstat.txt", 20, root)
        exec("cat /proc/interrupts", "proc_interrupts.txt", 20, root)
        exec("cat /proc/net/dev", "proc_net_dev.txt", 20, root)
        exec("ip addr", "ip_addr.txt", 20, root)
        exec("ip route", "ip_route.txt", 20, root)
        exec("settings list global", "settings_global.txt", 20, root)
        exec("settings list system", "settings_system.txt", 20, root)
        exec("settings list secure", "settings_secure.txt", 20, root)
        exec("getenforce", "selinux.txt", 10, root)
        exec("dumpsys -l", "dumpsys_services.txt", 30, root)
    }

    private fun exec(command: String, fileName: String, timeout: Long, root: Boolean) {
        RootShell.execToFile(
            command = command,
            outputFile = File(systemDir, fileName),
            timeoutSeconds = timeout,
            useRoot = root,
        )
    }

    private fun copyCrashArtifacts() {
        if (options.anrTombstones) {
            copyDirectory("/data/anr", File(crashDir, "anr"), timeout = 90)
            copyDirectory("/data/tombstones", File(crashDir, "tombstones"), timeout = 120)
            copyDirectory("/sys/fs/pstore", File(crashDir, "pstore"), timeout = 60)
        }
        if (options.dropbox) {
            copyDirectory("/data/system/dropbox", File(crashDir, "dropbox"), timeout = 180)
        }
    }

    private fun copyDirectory(source: String, destination: File, timeout: Long) {
        destination.mkdirs()
        val destinationPath = destination.absolutePath
        RootShell.run(
            command = "cp -af '$source/.' '$destinationPath/' 2>/dev/null; " +
                "chmod -R a+rX '$destinationPath' 2>/dev/null; true",
            timeoutSeconds = timeout,
            useRoot = true,
        )
    }

    private fun writeSnapshotManifest() {
        val files = mutableListOf<String>()
        systemDir.walkTopDown().filter { it.isFile }.forEach {
            files += it.relativeTo(sessionDir).invariantSeparatorsPath
        }
        crashDir.walkTopDown().filter { it.isFile }.forEach {
            files += it.relativeTo(sessionDir).invariantSeparatorsPath
        }
        File(metaDir, "snapshot_files.json").writeText(
            JSONObject().put("files", files).toString(2),
        )
    }

    private fun optionsToJson(): JSONObject = JSONObject()
        .put("logcat", options.logcat)
        .put("dmesg", options.dmesg)
        .put("dumpsys", options.dumpsys)
        .put("system_snapshot", options.systemSnapshot)
        .put("anr_tombstones", options.anrTombstones)
        .put("dropbox", options.dropbox)
        .put("screen_record", options.screenRecord)
        .put("audio", options.audio)
        .put("bitrate_mbps", options.bitrateMbps)

    fun fileSize(): Long {
        return sessionDir.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }
}
