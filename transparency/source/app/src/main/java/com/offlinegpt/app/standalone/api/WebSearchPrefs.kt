package com.offlinegpt.app.standalone.api

import android.content.Context
import androidx.core.content.edit
import com.offlinegpt.app.standalone.R
import com.offlinegpt.app.standalone.utils.DeviceSecretCipher

/** Primary web search backends (DDG keyless; Brave/Tavily BYOK). */
enum class WebSearchEngine(val id: String) {
    DDG_LITE("ddg_lite"),
    BRAVE("brave"),
    TAVILY("tavily");

    val requiresKey: Boolean
        get() = this == BRAVE || this == TAVILY

    companion object {
        fun fromId(id: String?): WebSearchEngine =
            entries.firstOrNull { it.id == id } ?: DDG_LITE
    }
}

/**
 * Dedicated store for web-search engine selection and BYOK keys.
 * Not [ApiTokenVault] / not the `{{TOKEN}}` gateway namespace.
 * Not included in chat export; excluded from Android auto-backup / device transfer.
 */
object WebSearchPrefs {
    const val PREFS_NAME = "WebSearchPrefs"
    private const val KEY_PRIMARY_ENGINE = "primary_web_search_engine"
    private const val KEY_BRAVE_API_KEY = "brave_api_key"
    private const val KEY_TAVILY_API_KEY = "tavily_api_key"

    fun getPrimaryEngine(context: Context): WebSearchEngine =
        readAppEngine(context) ?: WebSearchEngine.DDG_LITE

    fun hasExplicitEngine(context: Context): Boolean = readAppEngine(context) != null

    fun effectiveEngine(context: Context): WebSearchEngine =
        readAppEngine(context) ?: WebSearchEngine.DDG_LITE

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun readAppEngine(context: Context): WebSearchEngine? {
        val stored = prefs(context)
        if (!stored.contains(KEY_PRIMARY_ENGINE)) return null
        val id = stored.getString(KEY_PRIMARY_ENGINE, null)
        if (id.equals("offlinegpt", ignoreCase = true)) {
            return when {
                hasTavilyKey(context) -> WebSearchEngine.TAVILY
                hasBraveKey(context) -> WebSearchEngine.BRAVE
                else -> null
            }
        }
        return WebSearchEngine.entries.firstOrNull { it.id == id } ?: WebSearchEngine.DDG_LITE
    }

    fun setPrimaryEngine(context: Context, engine: WebSearchEngine) {
        prefs(context).edit { putString(KEY_PRIMARY_ENGINE, engine.id) }
    }

    fun getBraveApiKey(context: Context): String {
        val raw = prefs(context).getString(KEY_BRAVE_API_KEY, "").orEmpty()
        if (raw.isBlank()) return ""
        val decrypted = DeviceSecretCipher.decryptOrMigrate(raw)
        if (decrypted.needsMigration && decrypted.value.isNotBlank()) {
            setBraveApiKey(context, decrypted.value)
        }
        return decrypted.value
    }

    fun setBraveApiKey(context: Context, key: String) {
        val trimmed = key.trim()
        prefs(context).edit {
            if (trimmed.isEmpty()) {
                remove(KEY_BRAVE_API_KEY)
            } else {
                putString(KEY_BRAVE_API_KEY, DeviceSecretCipher.encrypt(trimmed))
            }
        }
    }

    fun clearBraveApiKey(context: Context) {
        prefs(context).edit {
            remove(KEY_BRAVE_API_KEY)
        }
        if (getPrimaryEngine(context) == WebSearchEngine.BRAVE) {
            setPrimaryEngine(context, WebSearchEngine.DDG_LITE)
        }
    }

    fun hasBraveKey(context: Context): Boolean = getBraveApiKey(context).isNotBlank()

    fun getTavilyApiKey(context: Context): String {
        val raw = prefs(context).getString(KEY_TAVILY_API_KEY, "").orEmpty()
        if (raw.isBlank()) return ""
        val decrypted = DeviceSecretCipher.decryptOrMigrate(raw)
        if (decrypted.needsMigration && decrypted.value.isNotBlank()) {
            setTavilyApiKey(context, decrypted.value)
        }
        return decrypted.value
    }

    fun setTavilyApiKey(context: Context, key: String) {
        val trimmed = key.trim()
        prefs(context).edit {
            if (trimmed.isEmpty()) {
                remove(KEY_TAVILY_API_KEY)
            } else {
                putString(KEY_TAVILY_API_KEY, DeviceSecretCipher.encrypt(trimmed))
            }
        }
    }

    fun clearTavilyApiKey(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            remove(KEY_TAVILY_API_KEY)
        }
        if (getPrimaryEngine(context) == WebSearchEngine.TAVILY) {
            setPrimaryEngine(context, WebSearchEngine.DDG_LITE)
        }
    }

    fun hasTavilyKey(context: Context): Boolean = getTavilyApiKey(context).isNotBlank()

    fun hasKey(context: Context, engine: WebSearchEngine): Boolean = when (engine) {
        WebSearchEngine.DDG_LITE -> true
        WebSearchEngine.BRAVE -> hasBraveKey(context)
        WebSearchEngine.TAVILY -> hasTavilyKey(context)
    }

    fun clearKey(context: Context, engine: WebSearchEngine) {
        when (engine) {
            WebSearchEngine.DDG_LITE -> Unit
            WebSearchEngine.BRAVE -> clearBraveApiKey(context)
            WebSearchEngine.TAVILY -> clearTavilyApiKey(context)
        }
    }

    fun setKey(context: Context, engine: WebSearchEngine, key: String) {
        when (engine) {
            WebSearchEngine.DDG_LITE -> Unit
            WebSearchEngine.BRAVE -> setBraveApiKey(context, key)
            WebSearchEngine.TAVILY -> setTavilyApiKey(context, key)
        }
    }

    fun getKey(context: Context, engine: WebSearchEngine): String = when (engine) {
        WebSearchEngine.DDG_LITE -> ""
        WebSearchEngine.BRAVE -> getBraveApiKey(context)
        WebSearchEngine.TAVILY -> getTavilyApiKey(context)
    }

    fun resolveRunnableEngine(context: Context): WebSearchEngine {
        val appEngine = readAppEngine(context) ?: WebSearchEngine.DDG_LITE
        return if (hasKey(context, appEngine)) appEngine else WebSearchEngine.DDG_LITE
    }

    fun titleRes(engine: WebSearchEngine): Int = when (engine) {
        WebSearchEngine.DDG_LITE -> R.string.web_search_engine_ddg_title
        WebSearchEngine.BRAVE -> R.string.web_search_engine_brave_title
        WebSearchEngine.TAVILY -> R.string.web_search_engine_tavily_title
    }

    fun subtitleRes(engine: WebSearchEngine): Int = when (engine) {
        WebSearchEngine.DDG_LITE -> R.string.web_search_engine_ddg_subtitle
        WebSearchEngine.BRAVE -> R.string.web_search_engine_brave_subtitle
        WebSearchEngine.TAVILY -> R.string.web_search_engine_tavily_subtitle
    }

    fun chipRes(engine: WebSearchEngine): Int = when (engine) {
        WebSearchEngine.DDG_LITE -> R.string.web_search_engine_chip_ddg
        WebSearchEngine.BRAVE -> R.string.web_search_engine_chip_brave
        WebSearchEngine.TAVILY -> R.string.web_search_engine_chip_tavily
    }

    fun keyLabelRes(engine: WebSearchEngine): Int = when (engine) {
        WebSearchEngine.BRAVE -> R.string.web_search_engine_settings_brave_key_label
        WebSearchEngine.TAVILY -> R.string.web_search_engine_settings_tavily_key_label
        WebSearchEngine.DDG_LITE -> R.string.web_search_engine_settings_title
    }

    fun displayTitle(context: Context, engine: WebSearchEngine): String =
        context.getString(titleRes(engine))
}
