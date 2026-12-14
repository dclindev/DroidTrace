package com.rainy.droittrace.capture

import java.io.File
import java.util.concurrent.TimeUnit

data class ShellResult(
    val exitCode: Int,
    val output: String,
    val timedOut: Boolean = false,
)

/**
 * Small helper around `su -c` / `sh -c`. Root is optional: when it is missing every
 * command still runs as the app user so the app degrades to a limited capture instead
 * of failing completely.
 */
object RootShell {
    @Volatile
    private var cachedRoot: Boolean? = null

    fun isRootAvailable(force: Boolean = false): Boolean {
        if (!force) cachedRoot?.let { return it }
        val result = run("id", timeoutSeconds = 10, useRoot = true)
        val granted = result.exitCode == 0 && result.output.contains("uid=0")
        cachedRoot = granted
        return granted
    }

    fun run(
        command: String,
        timeoutSeconds: Long = 60,
        useRoot: Boolean = true,
    ): ShellResult {
        val process = try {
            val builder = if (useRoot) {
                ProcessBuilder("su", "-c", command)
            } else {
                ProcessBuilder("sh", "-c", command)
            }
            builder.redirectErrorStream(true)
            builder.start()
        } catch (t: Throwable) {
            return ShellResult(-1, t.message ?: "无法启动 shell")
        }

        val output = StringBuilder()
        val reader = Thread {
            try {
                process.inputStream.bufferedReader().use { stream ->
                    val buffer = CharArray(8192)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        synchronized(output) { output.append(buffer, 0, count) }
                    }
                }
            } catch (_: Throwable) {
                // The process may be killed while reading.
            }
        }.apply {
            isDaemon = true
            start()
        }

        return try {
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                reader.join(1000)
                ShellResult(-1, synchronized(output) { output.toString() }, timedOut = true)
            } else {
                reader.join(2000)
                ShellResult(process.exitValue(), synchronized(output) { output.toString() })
            }
        } catch (t: Throwable) {
            process.destroyForcibly()
            ShellResult(-1, synchronized(output) { output.toString() })
        }
    }

    /**
     * Runs a command and redirects its output straight to [outputFile]. This keeps large
     * dumps (`dumpsys` can be tens of megabytes) out of the JVM heap.
     */
    fun execToFile(
        command: String,
        outputFile: File,
        timeoutSeconds: Long = 120,
        useRoot: Boolean = true,
    ): ShellResult {
        outputFile.parentFile?.mkdirs()
        val process = try {
            val builder = if (useRoot) {
                ProcessBuilder("su", "-c", command)
            } else {
                ProcessBuilder("sh", "-c", command)
            }
            builder.redirectErrorStream(true)
            builder.start()
        } catch (t: Throwable) {
            outputFile.writeText("无法启动 shell: ${t.message}\n")
            return ShellResult(-1, t.message ?: "无法启动 shell")
        }

        val copier = Thread {
            try {
                outputFile.outputStream().buffered().use { sink ->
                    process.inputStream.use { source -> source.copyTo(sink) }
                }
            } catch (_: Throwable) {
                // Best effort only.
            }
        }.apply {
            isDaemon = true
            start()
        }

        return try {
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                copier.join(1000)
                outputFile.appendText("\n\n[命令执行超时，已强制结束]\n")
                ShellResult(-1, "", timedOut = true)
            } else {
                copier.join(3000)
                ShellResult(process.exitValue(), "")
            }
        } catch (t: Throwable) {
            process.destroyForcibly()
            ShellResult(-1, t.message ?: "")
        }
    }

    fun startStreaming(
        command: String,
        scriptFile: File,
        pidFile: File,
        logFile: File,
        useRoot: Boolean,
    ): StreamingProcess? {
        return try {
            scriptFile.parentFile?.mkdirs()
            pidFile.parentFile?.mkdirs()
            logFile.parentFile?.mkdirs()
            scriptFile.writeText(
                "#!/system/bin/sh\necho \$\$ > '${pidFile.absolutePath}'\nexec $command\n",
            )
            val builder = if (useRoot) {
                ProcessBuilder("su", "-c", "sh '${scriptFile.absolutePath}'")
            } else {
                ProcessBuilder("sh", "'${scriptFile.absolutePath}'")
            }
            builder.redirectErrorStream(true)
            builder.redirectOutput(logFile)
            val process = builder.start()
            StreamingProcess(process, pidFile, logFile, useRoot)
        } catch (t: Throwable) {
            logFile.parentFile?.mkdirs()
            logFile.writeText("无法启动日志流: ${t.message}\n")
            null
        }
    }
}

class StreamingProcess(
    private val process: Process,
    private val pidFile: File,
    val logFile: File,
    private val useRoot: Boolean,
) {
    fun stop() {
        val pid = pidFile.readText().trim().toLongOrNull()
        if (pid != null) {
            RootShell.run("kill -TERM $pid 2>/dev/null", timeoutSeconds = 6, useRoot = useRoot)
        }
        try {
            process.destroy()
            process.waitFor(2, TimeUnit.SECONDS)
        } catch (_: Throwable) {
            process.destroyForcibly()
        }
        pidFile.delete()
    }
}
