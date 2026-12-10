package com.offlinegpt.app.standalone.utils

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.offlinegpt.app.standalone.BuildConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Purely local, on-demand reader for Android [ApplicationExitInfo] history (API 30+).
 *
 * - Never sends telemetry or network requests.
 * - Never shows automatic popups.
 * - Deliberately omits stack traces, raw exception descriptions, file paths, and user content.
 */
object ProcessExitDiagnostics {

    enum class ExitCategory {
        SYSTEM_MEMORY,
        APP_CRASH_OR_ANR,
        NORMAL_OR_USER,
        OTHER,
    }

    data class ExitRecord(
        val timestampMs: Long,
        val reasonCode: Int,
        val reasonName: String,
        val importanceName: String,
        val pssMb: Long,
        val rssMb: Long,
        val category: ExitCategory,
    )

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    fun readRecentExits(context: Context, maxResults: Int = 8): List<ExitRecord> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        return runCatching {
            val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return emptyList()
            val raw = am.getHistoricalProcessExitReasons(
                context.packageName,
                0,
                maxResults.coerceIn(1, 16),
            )
            raw.map { info ->
                ExitRecord(
                    timestampMs = info.timestamp,
                    reasonCode = info.reason,
                    reasonName = reasonCodeToName(info.reason),
                    importanceName = importanceToName(info.importance),
                    pssMb = (info.pss / 1024L).coerceAtLeast(0L),
                    rssMb = (info.rss / 1024L).coerceAtLeast(0L),
                    category = classifyReason(info.reason),
                )
            }
        }.getOrDefault(emptyList())
    }

    internal fun classifyReason(reasonCode: Int): ExitCategory = when (reasonCode) {
        ApplicationExitInfo.REASON_LOW_MEMORY,
        ApplicationExitInfo.REASON_FREEZER,
        -> ExitCategory.SYSTEM_MEMORY

        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
        -> ExitCategory.APP_CRASH_OR_ANR

        ApplicationExitInfo.REASON_EXIT_SELF,
        ApplicationExitInfo.REASON_USER_REQUESTED,
        ApplicationExitInfo.REASON_USER_STOPPED,
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE,
        ApplicationExitInfo.REASON_PACKAGE_UPDATED,
        -> ExitCategory.NORMAL_OR_USER

        else -> ExitCategory.OTHER
    }

    internal fun reasonCodeToName(reasonCode: Int): String = when (reasonCode) {
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        ApplicationExitInfo.REASON_FREEZER -> "FREEZER"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "PACKAGE_STATE_CHANGE"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "PACKAGE_UPDATED"
        else -> "UNKNOWN($reasonCode)"
    }

    internal fun importanceToName(importance: Int): String = when (importance) {
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "FOREGROUND"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "FOREGROUND_SERVICE"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "VISIBLE"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "PERCEPTIBLE"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> "SERVICE"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> "CACHED"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE -> "GONE"
        else -> "IMP($importance)"
    }

    fun formatTimestampUtc(timestampMs: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(timestampMs))
    }

    /**
     * Privacy-safe plain-text report for manual user copy/paste.
     * Contains only app version, Android API level, device total RAM, and exit reason metadata.
     */
    fun formatReportForClipboard(context: Context, entries: List<ExitRecord>): String {
        val totalRamMb = runCatching {
            val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            mi.totalMem / (1024L * 1024L)
        }.getOrDefault(0L)

        return buildString {
            appendLine("OfflineGPT Standalone — Local Process Exit Diagnostics")
            appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Android SDK: ${Build.VERSION.SDK_INT} | Total RAM: ${totalRamMb} MB")
            appendLine("---")
            if (entries.isEmpty()) {
                appendLine("No recorded process exit events.")
            } else {
                entries.forEachIndexed { index, e ->
                    appendLine(
                        "${index + 1}. ${formatTimestampUtc(e.timestampMs)} | " +
                            "reason=${e.reasonName}(${e.reasonCode}) | " +
                            "category=${e.category.name} | " +
                            "state=${e.importanceName} | " +
                            "PSS=${e.pssMb}MB RSS=${e.rssMb}MB",
                    )
                }
            }
        }.trimEnd()
    }
}
