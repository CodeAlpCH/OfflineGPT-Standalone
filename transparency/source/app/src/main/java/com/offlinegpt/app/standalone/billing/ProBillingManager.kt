package com.offlinegpt.app.standalone.billing

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * No-op entitlement holder for standalone builds where all features are available locally
 * without external billing libraries or network dependencies.
 */
class ProBillingManager(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("OfflineGPTPrefs", Context.MODE_PRIVATE)

    var isProUser by mutableStateOf(prefs.getBoolean(FeatureAccess.LEGACY_PRO_OWNED_PREF_KEY, false))
        private set

    var proPrice by mutableStateOf("")
        private set

    fun start() = Unit

    fun refreshPurchases() = Unit

    fun setGrantEventListener(listener: ((ProGrantEvent) -> Unit)?) = Unit

    fun launchPurchase(activity: Activity): Boolean = false

    fun restorePurchases(onComplete: (ProRestoreResult) -> Unit) {
        onComplete(ProRestoreResult.Completed(isProUser))
    }
}

enum class ProGrantEvent {
    Purchased,
    Restored,
}

sealed interface ProRestoreResult {
    data class Completed(val isProUser: Boolean) : ProRestoreResult
    data class Failed(val debugMessage: String = "") : ProRestoreResult
}
