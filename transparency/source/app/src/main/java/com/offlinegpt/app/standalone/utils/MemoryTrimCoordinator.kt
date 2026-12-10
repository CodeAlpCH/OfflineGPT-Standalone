package com.offlinegpt.app.standalone.utils

import android.content.ComponentCallbacks2
import android.content.Context
import android.util.Log
import coil3.SingletonImageLoader
import com.offlinegpt.app.standalone.chat.AnswerLinkMetadataCache
import com.offlinegpt.app.standalone.chat.WebSearchFaviconCache
import com.offlinegpt.app.standalone.chat.WhisperModelManager
import com.offlinegpt.app.standalone.service.SDBackendService
import com.offlinegpt.app.standalone.tts.TtsManager

/**
 * Coordinates safe release of idle secondary native runtimes and expendable in-memory caches
 * on Android background / memory-trim events.
 *
 * Design guarantees:
 * - Android 14+ (API 34+) compatible: responds to [ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN]
 *   and [ComponentCallbacks2.TRIM_MEMORY_BACKGROUND] (the only levels reliably dispatched on
 *   Android 14+), plus legacy critical/complete levels on older Android versions.
 * - NEVER unloads the active main LLM (llama.cpp / LiteRT-LM / MNN Vision).
 * - NEVER interrupts in-progress SD image generation, Whisper recording/transcription, or TTS playback.
 * - Every released secondary runtime reloads automatically on next use.
 */
object MemoryTrimCoordinator {

    private const val TAG = "MemoryTrimCoordinator"

    data class TrimReport(
        val triggered: Boolean,
        val stoppedIdleSdBackend: Boolean = false,
        val unloadedIdleWhisper: Boolean = false,
        val releasedIdleSupertonicTts: Boolean = false,
        val clearedInMemoryCaches: Boolean = false,
    )

    /**
     * Returns true when [level] indicates the app UI is hidden in the background (API 34+
     * primary trim signals: [ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN] /
     * [ComponentCallbacks2.TRIM_MEMORY_BACKGROUND]) or legacy critical running pressure
     * on Android <= 13.
     */
    @Suppress("DEPRECATION")
    fun shouldTrimIdleResources(level: Int): Boolean =
        level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL

    fun onTrimMemory(context: Context, level: Int): TrimReport {
        if (!shouldTrimIdleResources(level)) {
            return TrimReport(triggered = false)
        }
        val report = releaseIdleSecondaryRuntimes(context.applicationContext, clearCaches = true)
        Log.d(
            TAG,
            "onTrimMemory(level=$level): sd=${report.stoppedIdleSdBackend}, " +
                "whisper=${report.unloadedIdleWhisper}, tts=${report.releasedIdleSupertonicTts}, " +
                "caches=${report.clearedInMemoryCaches}",
        )
        return report
    }

    /**
     * Safely releases idle secondary native runtimes (SD backend child process, Whisper GGML,
     * Supertonic ONNX sessions) and optionally expendable in-memory caches.
     *
     * Active operations are strictly checked and never interrupted.
     */
    fun releaseIdleSecondaryRuntimes(
        context: Context,
        clearCaches: Boolean = true,
    ): TrimReport {
        val appCtx = context.applicationContext

        // 1. Idle Stable Diffusion child process (libstable_diffusion_core.so)
        val stoppedSd = if (
            !SDBackendService.isGenerationInProgress &&
            SDBackendService.backendState.value !is SDBackendService.BackendState.Idle
        ) {
            runCatching {
                SDBackendService.stopAndRelease(appCtx)
                true
            }.getOrDefault(false)
        } else {
            false
        }

        // 2. Idle Whisper native model (only if no recording/transcription/load is active)
        val unloadedWhisper = runCatching {
            WhisperModelManager.unloadIfIdle()
        }.getOrDefault(false)

        // 3. Idle Supertonic ONNX TTS sessions (only if no playback/streaming/preview is active)
        val releasedTts = runCatching {
            TtsManager.releaseIdleSupertonicForMemoryTrim()
        }.getOrDefault(false)

        // 4. Expendable in-memory caches (disk caches stay intact)
        var clearedCaches = false
        if (clearCaches) {
            runCatching { AnswerLinkMetadataCache.clear() }
            runCatching { WebSearchFaviconCache.clearMemoryCache() }
            runCatching { SingletonImageLoader.get(appCtx).memoryCache?.clear() }
            clearedCaches = true
        }

        return TrimReport(
            triggered = true,
            stoppedIdleSdBackend = stoppedSd,
            unloadedIdleWhisper = unloadedWhisper,
            releasedIdleSupertonicTts = releasedTts,
            clearedInMemoryCaches = clearedCaches,
        )
    }
}
