package com.offlinegpt.app.standalone.utils

import com.offlinegpt.app.standalone.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.UnknownHostException

/**
 * Purely manual GitHub Releases update checker for OfflineGPT Standalone.
 *
 * - Contacts GitHub ONLY when [checkForUpdate] is explicitly invoked by the user.
 * - Uses strict HTTPS via [NetworkTransportPolicy].
 * - Sends no user data, device identifiers, or telemetry.
 */
object GitHubUpdateChecker {

    const val REPO_OWNER = "CodeAlpCH"
    const val REPO_NAME = "OfflineGPT-Standalone"
    const val REPO_URL = "https://github.com/$REPO_OWNER/$REPO_NAME"
    const val RELEASES_FALLBACK_URL = "$REPO_URL/releases/latest"
    const val LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val MAX_RESPONSE_BYTES = 256 * 1024

    sealed interface CheckResult {
        data class UpToDate(
            val installedVersion: String,
            val latestVersion: String,
            val releaseUrl: String,
        ) : CheckResult

        data class UpdateAvailable(
            val installedVersion: String,
            val latestVersion: String,
            val releaseUrl: String,
        ) : CheckResult

        data class Error(
            val installedVersion: String,
            val kind: ErrorKind,
        ) : CheckResult
    }

    enum class ErrorKind {
        OFFLINE_OR_NETWORK,
        NO_RELEASE_FOUND,
        SERVER_OR_PARSE,
    }

    internal data class ParsedRelease(
        val version: String,
        val htmlUrl: String,
    )

    suspend fun checkForUpdate(
        installedVersion: String = BuildConfig.VERSION_NAME,
    ): CheckResult = withContext(Dispatchers.IO) {
        try {
            val conn = NetworkTransportPolicy.openValidatedPublicHttpsConnection(
                initialUrl = LATEST_RELEASE_API_URL,
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                readTimeoutMs = READ_TIMEOUT_MS,
                headers = mapOf(
                    "Accept" to "application/vnd.github+json",
                    "X-GitHub-Api-Version" to "2022-11-28",
                    "User-Agent" to "OfflineGPT-Standalone/${BuildConfig.VERSION_NAME}",
                ),
            ) ?: return@withContext CheckResult.Error(installedVersion, ErrorKind.OFFLINE_OR_NETWORK)
            try {
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                    return@withContext CheckResult.Error(installedVersion, ErrorKind.NO_RELEASE_FOUND)
                }
                if (code !in 200..299) {
                    return@withContext CheckResult.Error(installedVersion, ErrorKind.SERVER_OR_PARSE)
                }
                val body = conn.inputStream.use { input ->
                    val buf = ByteArray(4096)
                    val out = java.io.ByteArrayOutputStream()
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        val allowed = minOf(n, MAX_RESPONSE_BYTES - total)
                        if (allowed > 0) {
                            out.write(buf, 0, allowed)
                            total += allowed
                        }
                        if (total >= MAX_RESPONSE_BYTES) break
                    }
                    out.toString(Charsets.UTF_8.name())
                }
                val parsed = parseLatestReleaseJson(body)
                    ?: return@withContext CheckResult.Error(installedVersion, ErrorKind.SERVER_OR_PARSE)
                evaluateRelease(installedVersion, parsed)
            } finally {
                conn.disconnect()
            }
        } catch (_: UnknownHostException) {
            CheckResult.Error(installedVersion, ErrorKind.OFFLINE_OR_NETWORK)
        } catch (_: IOException) {
            CheckResult.Error(installedVersion, ErrorKind.OFFLINE_OR_NETWORK)
        } catch (_: Exception) {
            CheckResult.Error(installedVersion, ErrorKind.SERVER_OR_PARSE)
        }
    }

    internal fun parseLatestReleaseJson(jsonText: String): ParsedRelease? {
        return runCatching {
            val obj = JSONObject(jsonText)
            if (obj.optBoolean("draft", false)) return null
            val rawTag = obj.optString("tag_name", "").trim()
            if (rawTag.isEmpty()) return null
            val version = normalizeVersion(rawTag)
            if (version.isEmpty()) return null
            val rawUrl = obj.optString("html_url", "").trim()
            val safeUrl = sanitizeReleaseUrl(rawUrl)
            ParsedRelease(version = version, htmlUrl = safeUrl)
        }.getOrNull()
    }

    internal fun evaluateRelease(
        installedVersion: String,
        release: ParsedRelease,
    ): CheckResult {
        val cmp = compareVersions(release.version, installedVersion)
        return if (cmp > 0) {
            CheckResult.UpdateAvailable(
                installedVersion = normalizeVersion(installedVersion),
                latestVersion = release.version,
                releaseUrl = release.htmlUrl,
            )
        } else {
            CheckResult.UpToDate(
                installedVersion = normalizeVersion(installedVersion),
                latestVersion = release.version,
                releaseUrl = release.htmlUrl,
            )
        }
    }

    internal fun sanitizeReleaseUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val expectedPrefix = "$REPO_URL/"
        return if (trimmed.startsWith(expectedPrefix, ignoreCase = true)) {
            trimmed
        } else {
            RELEASES_FALLBACK_URL
        }
    }

    internal fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V").trim()

    /**
     * Compares two semantic version strings (e.g., "3.2.4", "v3.10.0", "3.2.5-rc1").
     * Returns > 0 if [a] > [b], < 0 if [a] < [b], or 0 if equal.
     * Pre-release suffixes (e.g. "-beta1") sort lower than the corresponding stable release.
     */
    internal fun compareVersions(a: String, b: String): Int {
        val normA = normalizeVersion(a)
        val normB = normalizeVersion(b)
        val (coreA, preA) = splitCoreAndPreRelease(normA)
        val (coreB, preB) = splitCoreAndPreRelease(normB)

        val numsA = coreA.split('.').map { it.toIntOrNull() ?: 0 }
        val numsB = coreB.split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(numsA.size, numsB.size)
        for (i in 0 until maxLen) {
            val va = numsA.getOrElse(i) { 0 }
            val vb = numsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }

        // Core versions are equal: stable > pre-release
        return when {
            preA == null && preB == null -> 0
            preA == null -> 1
            preB == null -> -1
            else -> preA.compareTo(preB, ignoreCase = true)
        }
    }

    private fun splitCoreAndPreRelease(version: String): Pair<String, String?> {
        val withoutBuild = version.substringBefore('+')
        val dashIdx = withoutBuild.indexOf('-')
        return if (dashIdx < 0) {
            withoutBuild to null
        } else {
            withoutBuild.substring(0, dashIdx) to withoutBuild.substring(dashIdx + 1).ifBlank { null }
        }
    }
}
