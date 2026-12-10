package com.offlinegpt.app.standalone

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.memory.MemoryCache
import com.offlinegpt.app.standalone.chat.AnswerLinkMetadata
import com.offlinegpt.app.standalone.chat.AnswerLinkMetadataCache
import com.offlinegpt.app.standalone.chat.WebSearchFaviconCache
import com.offlinegpt.app.standalone.chat.WhisperModelManager
import com.offlinegpt.app.standalone.service.SDBackendService
import com.offlinegpt.app.standalone.utils.MemoryTrimCoordinator
import com.offlinegpt.app.standalone.utils.ProcessExitDiagnostics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device Stage 4 verification for stability hardening (Stufen 1, 2A, 3).
 * Runs inside the side-by-side `qaDebug` package (`com.offlinegpt.app.standalone.qa`)
 * without modifying or disturbing the user's installed production app.
 */
@RunWith(AndroidJUnit4::class)
class StabilityHardeningInstrumentedTest {

    companion object {
        private const val TAG = "StabilityTestDevice"
    }

    @Test
    fun stage1_processExitDiagnostics_readsRealDeviceHistoryAndFormatsSafeReport() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue("Expected API >= 30 on test device", ProcessExitDiagnostics.isSupported())

        val exits = ProcessExitDiagnostics.readRecentExits(ctx, maxResults = 8)
        val report = ProcessExitDiagnostics.formatReportForClipboard(ctx, exits)
        Log.i(TAG, "ProcessExitDiagnostics report (count=${exits.size}):\n$report")

        assertTrue(report.contains("OfflineGPT Standalone"))
        assertTrue(report.contains("Android SDK:"))
        assertTrue(report.contains("Total RAM:"))
        assertFalse("Report must not leak raw file paths", report.contains("/data/user/"))
    }

    @Test
    fun stage2a_memoryTrim_releasesExpendableCachesAndMeasuresCoilMemoryDrop() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val imageLoader = SingletonImageLoader.get(ctx)
        val memCache = imageLoader.memoryCache
        assertNotNull("Coil memory cache should exist", memCache)

        // Populate expendable in-memory caches (~16 MB of test bitmaps + link metadata)
        val bitmaps = mutableListOf<Bitmap>()
        repeat(8) { i ->
            val bmp = Bitmap.createBitmap(1024, 512, Bitmap.Config.ARGB_8888) // ~2 MB each
            bitmaps += bmp
            memCache!!.set(
                MemoryCache.Key("stability_test_bmp_$i"),
                MemoryCache.Value(bmp.asImage()),
            )
        }
        repeat(50) { i ->
            val url = "https://example.org/test-article-$i"
            AnswerLinkMetadataCache.store(
                url,
                AnswerLinkMetadata(
                    pageUrl = url,
                    title = "Article $i",
                    description = "Cached metadata entry $i",
                ),
            )
        }
        bitmaps.clear()

        val cacheBytesBefore = memCache!!.size
        val miBefore = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
        Log.i(
            TAG,
            "BEFORE TRIM_MEMORY_UI_HIDDEN: coilCacheBytes=$cacheBytesBefore, totalPssKb=${miBefore.totalPss}",
        )
        assertTrue("Expected populated Coil memory cache before trim", cacheBytesBefore > 0L)
        assertTrue(AnswerLinkMetadataCache.lookup("https://example.org/test-article-0").first)

        // Trigger Android 14+ background trim signal
        val report = MemoryTrimCoordinator.onTrimMemory(ctx, ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertTrue(report.triggered)
        assertTrue(report.clearedInMemoryCaches)

        // Hint GC so PSS measurement reflects released bitmap allocations
        System.gc()
        Thread.sleep(250)

        val cacheBytesAfter = memCache.size
        val miAfter = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
        Log.i(
            TAG,
            "AFTER TRIM_MEMORY_UI_HIDDEN: coilCacheBytes=$cacheBytesAfter, totalPssKb=${miAfter.totalPss}, " +
                "sd=${report.stoppedIdleSdBackend}, whisper=${report.unloadedIdleWhisper}, tts=${report.releasedIdleSupertonicTts}",
        )

        assertEquals("Coil memory cache should be empty after TRIM_MEMORY_UI_HIDDEN", 0L, cacheBytesAfter)
        assertFalse("Link metadata cache should be cleared", AnswerLinkMetadataCache.lookup("https://example.org/test-article-0").first)
        WebSearchFaviconCache.clearMemoryCache()
    }

    @Test
    fun stage2a_busyGuards_protectActiveOperationsFromTrim() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext

        // 1. Whisper busy guard
        WhisperModelManager.beginVoiceSession()
        try {
            assertTrue(WhisperModelManager.isVoiceSessionActive())
            val report = MemoryTrimCoordinator.onTrimMemory(ctx, ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
            assertTrue(report.triggered)
            assertFalse("Whisper must not unload during active voice session", report.unloadedIdleWhisper)
        } finally {
            WhisperModelManager.endVoiceSession()
        }
        assertFalse(WhisperModelManager.isVoiceSessionActive())

        // 2. Stable Diffusion busy guard
        SDBackendService.setGenerationInProgress(true)
        try {
            val report = MemoryTrimCoordinator.onTrimMemory(ctx, ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
            assertTrue(report.triggered)
            assertFalse("SD backend must not stop while generation is in progress", report.stoppedIdleSdBackend)
        } finally {
            SDBackendService.setGenerationInProgress(false)
        }
    }
}
