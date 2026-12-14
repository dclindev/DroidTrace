package com.rainy.droittrace.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.rainy.droittrace.capture.DeviceInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CaptureRecord(
    val file: File,
    val createdAt: Long,
    val sizeBytes: Long,
) {
    val displayName: String
        get() = file.name.removeSuffix(".zip")
}

object CaptureStore {
    fun capturesDir(context: Context): File {
        return File(context.filesDir, "captures").apply { mkdirs() }
    }

    fun list(context: Context): List<CaptureRecord> {
        val dir = capturesDir(context)
        return dir.listFiles()
            ?.filter { it.isFile && it.extension.equals("zip", ignoreCase = true) }
            ?.map { CaptureRecord(it, it.lastModified(), it.length()) }
            ?.sortedByDescending { it.createdAt }
            ?: emptyList()
    }

    fun totalSize(context: Context): Long = list(context).sumOf { it.sizeBytes }

    fun delete(record: CaptureRecord): Boolean = record.file.delete()

    fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
            clipData = ClipData.newRawUri("DroidTrace", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, "分享 DroidTrace 日志包").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun formatTime(millis: Long): String {
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(millis))
    }

    fun formatSize(bytes: Long): String = DeviceInfo.formatBytes(bytes)
}
