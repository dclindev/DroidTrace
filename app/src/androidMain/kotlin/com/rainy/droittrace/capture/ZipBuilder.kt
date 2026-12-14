package com.rainy.droittrace.capture

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object ZipBuilder {
    fun zip(sourceDir: File, zipFile: File): File {
        zipFile.parentFile?.mkdirs()
        val temporary = File(zipFile.parentFile, "${zipFile.name}.part")
        if (temporary.exists()) temporary.delete()

        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(temporary))).use { output ->
                output.setLevel(6)
                sourceDir.walkTopDown()
                    .filter { it.isFile }
                    .filterNot { it.relativeTo(sourceDir).invariantSeparatorsPath.startsWith(".scripts/") }
                    .sortedBy { it.relativeTo(sourceDir).invariantSeparatorsPath }
                    .forEach { file ->
                        val entryName = file.relativeTo(sourceDir).invariantSeparatorsPath
                        val entry = ZipEntry(entryName).apply { time = file.lastModified() }
                        output.putNextEntry(entry)
                        file.inputStream().buffered().use { input -> input.copyTo(output) }
                        output.closeEntry()
                    }
            }
        } catch (t: Throwable) {
            temporary.delete()
            throw t
        }

        if (zipFile.exists()) zipFile.delete()
        if (!temporary.renameTo(zipFile)) {
            temporary.copyTo(zipFile, overwrite = true)
            temporary.delete()
        }
        return zipFile
    }
}
