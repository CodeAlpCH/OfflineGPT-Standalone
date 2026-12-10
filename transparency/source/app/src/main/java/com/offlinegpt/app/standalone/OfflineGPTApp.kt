package com.offlinegpt.app.standalone

import android.app.Application
import android.util.Log
import androidx.core.content.edit
import com.offlinegpt.app.standalone.billing.ProBillingManager
import com.offlinegpt.app.standalone.chat.GgufGpuLoadSafety
import com.offlinegpt.app.standalone.chat.isModelActiveState
import com.offlinegpt.app.standalone.chat.isModelLoadingState
import com.offlinegpt.app.standalone.utils.MemoryTrimCoordinator

/**
 * Application entry point. Resets persisted active-model flags on cold process start so a fresh
 * process never auto-loads a native model without explicit user action, and routes Android
 * memory-trim callbacks to [MemoryTrimCoordinator].
 */
class OfflineGPTApp : Application() {
    /** No-op entitlement holder for standalone builds. */
    val proBillingManager by lazy { ProBillingManager(this) }

    override fun onCreate() {
        Log.d("OfflineGPTStartup", "Application.onCreate: entered")
        super.onCreate()
        if (!AppProcess.isMainProcess(this)) {
            Log.i("OfflineGPTStartup", "Application.onCreate: helper process ${AppProcess.currentName(this)}, skipping app startup")
            return
        }
        if (BuildConfig.DEBUG) {
            com.offlinegpt.app.standalone.litert.LitertPhaseAMemoryProbe.attach(this)
            com.offlinegpt.app.standalone.litert.LitertPhaseAMemoryProbe.logReadyHint()
        }
        getSharedPreferences("ai_settings", MODE_PRIVATE).edit {
            putBoolean("isModelActive", false)
        }
        isModelActiveState.value = false
        isModelLoadingState.value = false
        GgufGpuLoadSafety.onAppProcessStart(this)
        proBillingManager.start()
        Log.d("OfflineGPTStartup", "Application.onCreate: finished")
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!AppProcess.isMainProcess(this)) return
        MemoryTrimCoordinator.onTrimMemory(this, level)
    }
}
