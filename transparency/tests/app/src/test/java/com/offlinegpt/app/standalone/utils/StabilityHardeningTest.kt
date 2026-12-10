package com.offlinegpt.app.standalone.utils

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ComponentCallbacks2
import com.offlinegpt.app.standalone.chat.AnswerLinkMetadata
import com.offlinegpt.app.standalone.chat.AnswerLinkMetadataCache
import com.offlinegpt.app.standalone.chat.WhisperModelManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StabilityHardeningTest {

    // Stage 1: Local ApplicationExitInfo Diagnostics

    @Test
    fun classifyReason_distinguishesMemoryCrashAndNormal() {
        assertEquals(
            ProcessExitDiagnostics.ExitCategory.SYSTEM_MEMORY,
            ProcessExitDiagnostics.classifyReason(ApplicationExitInfo.REASON_LOW_MEMORY),
        )
        assertEquals(
            ProcessExitDiagnostics.ExitCategory.SYSTEM_MEMORY,
            ProcessExitDiagnostics.classifyReason(ApplicationExitInfo.REASON_FREEZER),
        )
        assertEquals(
            ProcessExitDiagnostics.ExitCategory.APP_CRASH_OR_ANR,
            ProcessExitDiagnostics.classifyReason(ApplicationExitInfo.REASON_CRASH),
        )
        assertEquals(
            ProcessExitDiagnostics.ExitCategory.APP_CRASH_OR_ANR,
            ProcessExitDiagnostics.classifyReason(ApplicationExitInfo.REASON_CRASH_NATIVE),
        )
        assertEquals(
            ProcessExitDiagnostics.ExitCategory.APP_CRASH_OR_ANR,
            ProcessExitDiagnostics.classifyReason(ApplicationExitInfo.REASON_ANR),
        )
        assertEquals(
            ProcessExitDiagnostics.ExitCategory.NORMAL_OR_USER,
            ProcessExitDiagnostics.classifyReason(ApplicationExitInfo.REASON_USER_REQUESTED),
        )
        assertEquals(
            ProcessExitDiagnostics.ExitCategory.NORMAL_OR_USER,
            ProcessExitDiagnostics.classifyReason(ApplicationExitInfo.REASON_EXIT_SELF),
        )
    }

    @Test
    fun formatReportForClipboard_containsOnlySafeDiagnosticMetadata() {
        val ctx = RuntimeEnvironment.getApplication()
        val sample = listOf(
            ProcessExitDiagnostics.ExitRecord(
                timestampMs = 1_765_382_400_000L,
                reasonCode = ApplicationExitInfo.REASON_LOW_MEMORY,
                reasonName = "LOW_MEMORY",
                importanceName = "CACHED",
                pssMb = 1280L,
                rssMb = 1490L,
                category = ProcessExitDiagnostics.ExitCategory.SYSTEM_MEMORY,
            ),
        )

        val report = ProcessExitDiagnostics.formatReportForClipboard(ctx, sample)
        assertTrue(report.contains("OfflineGPT Standalone"))
        assertTrue(report.contains("LOW_MEMORY"))
        assertTrue(report.contains("SYSTEM_MEMORY"))
        assertTrue(report.contains("PSS=1280MB"))
        assertTrue(report.contains("RSS=1490MB"))
        assertTrue(report.contains("Android SDK:"))
        assertFalse(report.contains("/data/user/"))
        assertFalse(report.contains("Exception"))
    }

    @Test
    fun importanceToName_mapsCommonProcessStates() {
        assertEquals(
            "CACHED",
            ProcessExitDiagnostics.importanceToName(ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED),
        )
        assertEquals(
            "FOREGROUND",
            ProcessExitDiagnostics.importanceToName(ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND),
        )
    }

    // Stage 2A: Android 14+ Memory Trim Coordinator

    @Test
    @Suppress("DEPRECATION")
    fun shouldTrimIdleResources_respectsAndroid14TrimSemantics() {
        // Android 14+ primary background signals: MUST trigger
        assertTrue(MemoryTrimCoordinator.shouldTrimIdleResources(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertTrue(MemoryTrimCoordinator.shouldTrimIdleResources(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertTrue(MemoryTrimCoordinator.shouldTrimIdleResources(ComponentCallbacks2.TRIM_MEMORY_MODERATE))
        assertTrue(MemoryTrimCoordinator.shouldTrimIdleResources(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))

        // Legacy Android <= 13 critical running pressure: MAY trigger idle secondary trim
        assertTrue(MemoryTrimCoordinator.shouldTrimIdleResources(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))

        // Mild foreground running pressure: MUST NOT trigger aggressive trim
        assertFalse(MemoryTrimCoordinator.shouldTrimIdleResources(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertFalse(MemoryTrimCoordinator.shouldTrimIdleResources(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
    }

    @Test
    fun onTrimMemory_uiHidden_clearsExpendableLinkMetadataCache() {
        val ctx = RuntimeEnvironment.getApplication()
        val url = "https://example.com/stability-test"
        AnswerLinkMetadataCache.store(
            url,
            AnswerLinkMetadata(
                pageUrl = url,
                title = "Example",
                description = "Cache entry",
            ),
        )
        assertTrue(AnswerLinkMetadataCache.lookup(url).first)

        val report = MemoryTrimCoordinator.onTrimMemory(ctx, ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertTrue(report.triggered)
        assertTrue(report.clearedInMemoryCaches)
        assertFalse(AnswerLinkMetadataCache.lookup(url).first)
    }

    @Test
    @Suppress("DEPRECATION")
    fun onTrimMemory_runningLow_doesNotClearCaches() {
        val ctx = RuntimeEnvironment.getApplication()
        val url = "https://example.com/keep-me"
        AnswerLinkMetadataCache.store(
            url,
            AnswerLinkMetadata(
                pageUrl = url,
                title = "Keep",
                description = "Foreground mild trim",
            ),
        )

        val report = MemoryTrimCoordinator.onTrimMemory(ctx, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertFalse(report.triggered)
        assertTrue(AnswerLinkMetadataCache.lookup(url).first)
        AnswerLinkMetadataCache.clear()
    }

    @Test
    fun whisperVoiceSessionGuard_preventsUnloadWhileActive() {
        assertFalse(WhisperModelManager.isVoiceSessionActive())
        WhisperModelManager.beginVoiceSession()
        try {
            assertTrue(WhisperModelManager.isVoiceSessionActive())
            assertFalse(WhisperModelManager.unloadIfIdle())
        } finally {
            WhisperModelManager.endVoiceSession()
        }
        assertFalse(WhisperModelManager.isVoiceSessionActive())
    }
}
