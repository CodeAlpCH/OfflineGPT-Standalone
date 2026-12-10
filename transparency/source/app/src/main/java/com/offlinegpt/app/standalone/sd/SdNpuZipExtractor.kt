package com.offlinegpt.app.standalone.sd

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipFile

object SdNpuZipExtractor {

    fun unzip(zipFile: File, targetDir: File, onProgress: ((Float) -> Unit)? = null) {
        if (!targetDir.exists()) targetDir.mkdirs()
        val canonicalTarget = targetDir.canonicalFile
        val targetPrefix = canonicalTarget.path + File.separator

        ZipFile(zipFile).use { zip ->
            val entries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
            val total = entries.size.coerceAtLeast(1)
            entries.forEachIndexed { index, entry ->
                val rawName = entry.name.replace('\\', '/')
                if (rawName.contains('\u0000') || rawName.split('/').any { it == ".." }) {
                    throw IOException("Unsafe zip entry path: ${entry.name}")
                }
                val fileName = rawName.substringAfterLast('/').trim()
                if (fileName.isEmpty() || fileName == "." || fileName == "..") {
                    throw IOException("Invalid zip entry filename: ${entry.name}")
                }
                val outFile = File(canonicalTarget, fileName).canonicalFile
                if (!outFile.path.startsWith(targetPrefix)) {
                    throw IOException("Zip Slip path traversal blocked: ${entry.name}")
                }
                outFile.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    FileOutputStream(outFile).use { output -> input.copyTo(output) }
                }
                onProgress?.invoke((index + 1f) / total)
            }
        }
    }
}
