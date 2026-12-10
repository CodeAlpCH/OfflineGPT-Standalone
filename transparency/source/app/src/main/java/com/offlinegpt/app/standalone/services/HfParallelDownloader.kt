package com.offlinegpt.app.standalone.services

import android.util.Log
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.util.concurrent.TimeUnit

/**
 * Hugging Face / CDN file downloader with parallel HTTP Range requests (hf_xet-style),
 * resume of partial chunks, and merge into the target file.
 *
 * Used for all large Hub artifacts in [DownloadService] (LLM, LiteRT, SD, vision).
 */
object HfParallelDownloader {

    private const val TAG = "HfParallelDownloader"

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    /** Use parallel ranges when file is at least this large. */
    private const val MIN_PARALLEL_BYTES = 2L * 1024 * 1024

    /** Target byte span per range request. */
    private const val RANGE_CHUNK_BYTES = 16L * 1024 * 1024

    /** Max concurrent range downloads. */
    private const val MAX_PARALLEL_CONNECTIONS = 8

    private const val IO_BUFFER_BYTES = 512 * 1024

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false)
            .addInterceptor(com.offlinegpt.app.standalone.utils.NetworkTransportPolicy.httpsOnlyInterceptor())
            .addNetworkInterceptor(com.offlinegpt.app.standalone.utils.NetworkTransportPolicy.httpsOnlyInterceptor())
            .build()
    }

    data class Progress(
        val downloadedBytes: Long,
        val totalBytes: Long,
    )

    private data class Probe(
        val url: String,
        val contentLength: Long,
        val acceptsRanges: Boolean,
        val linkedSha256: String? = null,
    )

    private val SHA256_HEX_PATTERN = Regex("^[0-9a-fA-F]{64}$")

    /**
     * Downloads [sourceUrl] into [outputFile].
     * Partial data and range parts live under [workDir] and are removed after success.
     *
     * Integrity verification:
     * - If [expectedSha256] is provided (pinned catalog hash), the merged file MUST match it.
     * - Otherwise, if Hugging Face Hub returns a 64-hex Git LFS `X-Linked-Etag` SHA-256 on
     *   `huggingface.co`, the merged file is verified against it in-flight during merge with
     *   no extra disk read pass.
     */
    fun download(
        sourceUrl: String,
        outputFile: File,
        workDir: File,
        isCancelled: () -> Boolean,
        onProgress: (Progress) -> Unit = {},
        expectedSizeBytes: Long = -1L,
        expectedSha256: String? = null,
    ) {
        workDir.mkdirs()
        outputFile.parentFile?.mkdirs()

        val sessionKey = "${outputFile.name}_${sourceUrl.hashCode().toUInt().toString(16)}"
        val sessionDir = File(workDir, "hf_$sessionKey")
        sessionDir.mkdirs()
        val mergedTemp = File(sessionDir, "merged.part")

        try {
            if (isCancelled()) throw CancelledException()

            val probe = probeUrl(sourceUrl)
            val totalBytes = when {
                probe.contentLength > 0L -> probe.contentLength
                expectedSizeBytes > 0L -> expectedSizeBytes
                else -> -1L
            }
            val targetSha256 = normalizeSha256(expectedSha256) ?: probe.linkedSha256

            Log.i(
                TAG,
                "start url=$sourceUrl resolved=${probe.url} bytes=$totalBytes ranges=${probe.acceptsRanges} " +
                    "sha256Check=${targetSha256 != null} target=${outputFile.absolutePath}"
            )

            val computedSha256: String? = when {
                totalBytes > 0L && probe.acceptsRanges && totalBytes >= MIN_PARALLEL_BYTES ->
                    downloadParallel(
                        url = probe.url,
                        totalBytes = totalBytes,
                        mergedTemp = mergedTemp,
                        sessionDir = sessionDir,
                        computeSha256 = targetSha256 != null,
                        isCancelled = isCancelled,
                        onProgress = onProgress,
                    )
                else -> {
                    downloadSequential(probe.url, mergedTemp, totalBytes, isCancelled, onProgress)
                    if (targetSha256 != null) computeFileSha256(mergedTemp, isCancelled) else null
                }
            }

            if (isCancelled()) throw CancelledException()

            if (totalBytes > 0L && mergedTemp.length() != totalBytes) {
                mergedTemp.delete()
                throw IllegalStateException("Download incomplete: ${mergedTemp.length()} / $totalBytes bytes")
            }
            if (totalBytes <= 0L && mergedTemp.length() == 0L) {
                mergedTemp.delete()
                throw IllegalStateException("Downloaded file is empty")
            }
            if (targetSha256 != null && !targetSha256.equals(computedSha256, ignoreCase = true)) {
                mergedTemp.delete()
                throw IllegalStateException(
                    "SHA-256 integrity verification failed for ${outputFile.name}",
                )
            }

            finalizeOutput(mergedTemp, outputFile)
            onProgress(Progress(outputFile.length(), if (totalBytes > 0L) totalBytes else outputFile.length()))
        } catch (e: CancelledException) {
            mergedTemp.delete()
            sessionDir.deleteRecursively()
            throw e
        } catch (e: OutOfMemoryError) {
            throw DownloadInterruptedException()
        } finally {
            sessionDir.deleteRecursively()
        }
    }

    class CancelledException : Exception("Download cancelled")

    /** The read could not allocate a small object. One retry already failed. */
    class DownloadInterruptedException : Exception()

    private fun probeUrl(sourceUrl: String): Probe {
        val headRequest = baseRequest(sourceUrl).head().build()
        client.newCall(headRequest).execute().use { response ->
            if (response.isSuccessful) {
                return Probe(
                    url = response.request.url.toString(),
                    contentLength = parseContentLength(response),
                    acceptsRanges = response.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true,
                    linkedSha256 = extractHfLinkedSha256(response),
                )
            }
        }

        // Some CDNs reject HEAD — probe with a 1-byte range GET.
        val rangeProbe = baseRequest(sourceUrl)
            .header("Range", "bytes=0-0")
            .get()
            .build()
        client.newCall(rangeProbe).execute().use { response ->
            if (response.code !in 200..206) {
                throw IllegalStateException("HTTP ${response.code} probing $sourceUrl")
            }
            val length = contentLengthFromRangeResponse(response)
                ?: parseContentLength(response)
            return Probe(
                url = response.request.url.toString(),
                contentLength = length,
                acceptsRanges = response.code == 206 ||
                    response.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true,
                linkedSha256 = extractHfLinkedSha256(response),
            )
        }
    }

    internal fun normalizeSha256(raw: String?): String? {
        val cleaned = raw?.trim()?.trim('"')?.lowercase().orEmpty()
        return cleaned.takeIf { SHA256_HEX_PATTERN.matches(it) }
    }

    private fun extractHfLinkedSha256(response: Response): String? {
        var current: Response? = response
        while (current != null) {
            val host = current.request.url.host.lowercase()
            if (host == "huggingface.co" || host.endsWith(".huggingface.co")) {
                val linked = normalizeSha256(current.header("X-Linked-Etag"))
                    ?: normalizeSha256(current.header("ETag"))
                if (linked != null) return linked
            }
            current = current.priorResponse
        }
        return null
    }

    private fun downloadParallel(
        url: String,
        totalBytes: Long,
        mergedTemp: File,
        sessionDir: File,
        computeSha256: Boolean,
        isCancelled: () -> Boolean,
        onProgress: (Progress) -> Unit,
    ): String? {
        mergedTemp.delete()

        val chunkCount = ((totalBytes + RANGE_CHUNK_BYTES - 1) / RANGE_CHUNK_BYTES)
            .toInt()
            .coerceIn(2, MAX_PARALLEL_CONNECTIONS * 4)
        val chunkSize = (totalBytes + chunkCount - 1) / chunkCount

        val downloaded = AtomicLong(0L)
        val lastProgressMs = AtomicLong(0L)
        val poolSize = chunkCount.coerceAtMost(MAX_PARALLEL_CONNECTIONS)
        val executor = Executors.newFixedThreadPool(poolSize)

        fun emitProgress(force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (!force && now - lastProgressMs.get() < 80L) return
            lastProgressMs.set(now)
            onProgress(Progress(downloaded.get(), totalBytes))
        }

        emitProgress(force = true)

        val failures = AtomicReference<Throwable?>(null)
        val futures = ArrayList<Future<*>>(chunkCount)

        try {
            for (index in 0 until chunkCount) {
                if (isCancelled()) throw CancelledException()
                val rangeStart = index * chunkSize
                val rangeEnd = minOf(totalBytes - 1, rangeStart + chunkSize - 1)
                val partFile = File(sessionDir, "part_${index.toString().padStart(4, '0')}")

                futures.add(
                    executor.submit {
                        try {
                            if (failures.get() != null) return@submit
                            downloadRange(url, rangeStart, rangeEnd, partFile, isCancelled) { delta ->
                                downloaded.addAndGet(delta)
                                emitProgress()
                            }
                        } catch (e: Throwable) {
                            failures.compareAndSet(null, e)
                        }
                    }
                )
            }

            futures.forEach { it.get() }
            failures.get()?.let { error ->
                if (error is OutOfMemoryError) throw DownloadInterruptedException()
                throw error
            }

            if (isCancelled()) throw CancelledException()

            val digest = mergeParts(sessionDir, chunkCount, mergedTemp, totalBytes, computeSha256)
            emitProgress(force = true)
            return digest
        } finally {
            executor.shutdownNow()
        }
    }

    private fun downloadRange(
        url: String,
        rangeStart: Long,
        rangeEnd: Long,
        partFile: File,
        isCancelled: () -> Boolean,
        onDelta: (Long) -> Unit,
    ) {
        try {
            downloadRangeOnce(url, rangeStart, rangeEnd, partFile, isCancelled, onDelta)
        } catch (_: OutOfMemoryError) {
            Log.w(TAG, "retry range $rangeStart-$rangeEnd after allocation failure")
            try {
                downloadRangeOnce(url, rangeStart, rangeEnd, partFile, isCancelled, onDelta)
            } catch (_: OutOfMemoryError) {
                throw DownloadInterruptedException()
            }
        }
    }

    private fun downloadRangeOnce(
        url: String,
        rangeStart: Long,
        rangeEnd: Long,
        partFile: File,
        isCancelled: () -> Boolean,
        onDelta: (Long) -> Unit,
    ) {
        val expectedBytes = rangeEnd - rangeStart + 1
        var resumeFrom = rangeStart
        if (partFile.exists()) {
            val existing = partFile.length()
            when {
                existing == expectedBytes -> return
                existing in 1 until expectedBytes -> resumeFrom = rangeStart + existing
                existing > expectedBytes -> {
                    partFile.delete()
                    resumeFrom = rangeStart
                }
            }
        }

        val request = baseRequest(url)
            .header("Range", "bytes=$resumeFrom-$rangeEnd")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            if (response.code !in listOf(200, 206)) {
                throw IllegalStateException("HTTP ${response.code} for range $resumeFrom-$rangeEnd")
            }
            val body = response.body
            val append = partFile.exists() && partFile.length() > 0L
            BufferedOutputStream(FileOutputStream(partFile, append), IO_BUFFER_BYTES).use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(IO_BUFFER_BYTES)
                    while (true) {
                        if (isCancelled()) throw CancelledException()
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        onDelta(read.toLong())
                    }
                }
            }
        }

        val actual = partFile.length()
        if (actual != expectedBytes) {
            partFile.delete()
            throw IllegalStateException("Range incomplete: $actual / $expectedBytes at $url")
        }
    }

    private fun mergeParts(
        sessionDir: File,
        chunkCount: Int,
        mergedTemp: File,
        totalBytes: Long,
        computeSha256: Boolean,
    ): String? {
        return try {
            mergePartsOnce(sessionDir, chunkCount, mergedTemp, totalBytes, computeSha256)
        } catch (_: OutOfMemoryError) {
            Log.w(TAG, "retry merge after allocation failure")
            try {
                mergePartsOnce(sessionDir, chunkCount, mergedTemp, totalBytes, computeSha256)
            } catch (_: OutOfMemoryError) {
                throw DownloadInterruptedException()
            }
        }
    }

    private fun mergePartsOnce(
        sessionDir: File,
        chunkCount: Int,
        mergedTemp: File,
        totalBytes: Long,
        computeSha256: Boolean,
    ): String? {
        mergedTemp.delete()
        val digest = if (computeSha256) java.security.MessageDigest.getInstance("SHA-256") else null
        val buffer = ByteArray(IO_BUFFER_BYTES)
        BufferedOutputStream(mergedTemp.outputStream(), IO_BUFFER_BYTES).use { out ->
            for (index in 0 until chunkCount) {
                val partFile = File(sessionDir, "part_${index.toString().padStart(4, '0')}")
                if (!partFile.isFile) {
                    throw IllegalStateException("Missing part ${partFile.name}")
                }
                FileInputStream(partFile).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        digest?.update(buffer, 0, read)
                    }
                }
            }
        }
        if (mergedTemp.length() != totalBytes) {
            mergedTemp.delete()
            throw IllegalStateException("Merge size mismatch: ${mergedTemp.length()} / $totalBytes")
        }
        return digest?.digest()?.joinToString("") { "%02x".format(it) }
    }

    internal fun computeFileSha256(file: File, isCancelled: () -> Boolean = { false }): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(IO_BUFFER_BYTES)
        FileInputStream(file).use { input ->
            while (true) {
                if (isCancelled()) throw CancelledException()
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun downloadSequential(
        url: String,
        mergedTemp: File,
        totalBytes: Long,
        isCancelled: () -> Boolean,
        onProgress: (Progress) -> Unit,
    ) {
        try {
            downloadSequentialOnce(url, mergedTemp, totalBytes, resume = false, isCancelled, onProgress)
        } catch (_: OutOfMemoryError) {
            Log.w(TAG, "retry sequential download after allocation failure")
            try {
                downloadSequentialOnce(url, mergedTemp, totalBytes, resume = true, isCancelled, onProgress)
            } catch (_: OutOfMemoryError) {
                throw DownloadInterruptedException()
            }
        }
    }

    private fun downloadSequentialOnce(
        url: String,
        mergedTemp: File,
        totalBytes: Long,
        resume: Boolean,
        isCancelled: () -> Boolean,
        onProgress: (Progress) -> Unit,
    ) {
        val already = if (resume && mergedTemp.exists()) mergedTemp.length() else 0L
        if (!resume) mergedTemp.delete()
        var downloaded = 0L
        var lastProgressMs = 0L

        val request = if (already > 0L) {
            baseRequest(url).header("Range", "bytes=$already-").get().build()
        } else {
            baseRequest(url).get().build()
        }
        client.newCall(request).execute().use { response ->
            if (already > 0L && response.code !in listOf(200, 206)) {
                throw IllegalStateException("HTTP ${response.code}: ${response.message}")
            }
            if (already == 0L && !response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}: ${response.message}")
            }
            val body = response.body
            val length = if (totalBytes > 0L) totalBytes else body.contentLength()
            val append = already > 0L && response.code == 206
            if (append) downloaded = already

            BufferedOutputStream(FileOutputStream(mergedTemp, append), IO_BUFFER_BYTES).use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(IO_BUFFER_BYTES)
                    while (true) {
                        if (isCancelled()) throw CancelledException()
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastProgressMs >= 80L) {
                            lastProgressMs = now
                            onProgress(Progress(downloaded, length))
                        }
                    }
                }
            }
        }
        onProgress(Progress(mergedTemp.length(), if (totalBytes > 0L) totalBytes else mergedTemp.length()))
    }

    private fun finalizeOutput(temp: File, output: File) {
        if (output.exists()) output.delete()
        if (!temp.renameTo(output)) {
            temp.inputStream().use { input ->
                BufferedOutputStream(output.outputStream(), IO_BUFFER_BYTES).use { output ->
                    input.copyTo(output, IO_BUFFER_BYTES)
                }
            }
            temp.delete()
        }
    }

    private fun baseRequest(url: String) = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Accept", "*/*")
        .header("Referer", "https://huggingface.co/")

    private fun parseContentLength(response: Response): Long {
        val header = response.header("Content-Length")?.toLongOrNull()
        if (header != null && header > 0L) return header
        val bodyLen = response.body.contentLength()
        return if (bodyLen > 0L) bodyLen else -1L
    }

    private fun contentLengthFromRangeResponse(response: Response): Long? {
        val contentRange = response.header("Content-Range") ?: return null
        // bytes 0-0/2583085056
        val totalPart = contentRange.substringAfterLast('/')
        return totalPart.toLongOrNull()?.takeIf { it > 0L }
    }
}
