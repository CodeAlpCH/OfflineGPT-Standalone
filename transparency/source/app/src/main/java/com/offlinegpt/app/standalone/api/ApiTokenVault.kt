package com.offlinegpt.app.standalone.api

import android.content.Context
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.offlinegpt.app.standalone.utils.DeviceSecretCipher
import java.util.regex.Pattern

/**
 * Stores named API tokens on device. Models reference tokens as {{token_name}}; values are
 * injected by the client and never sent to the model in plain form.
 */
object ApiTokenVault {
    private const val PREFS_NAME = "ApiTokenVault"
    private const val KEY_TOKENS = "tokens_json"
    private val gson = Gson()
    private val tokenPattern = Pattern.compile("\\{\\{([a-zA-Z0-9_]+)\\}\\}")

    fun listTokenNames(context: Context): List<String> =
        loadMap(context).keys.sorted()

    fun saveToken(context: Context, name: String, value: String) {
        val key = name.trim()
        if (key.isBlank()) return
        val map = loadMap(context).toMutableMap()
        map[key] = value
        persist(context, map)
    }

    fun deleteToken(context: Context, name: String) {
        val map = loadMap(context).toMutableMap()
        map.remove(name.trim())
        persist(context, map)
    }

    fun hasToken(context: Context, name: String): Boolean =
        loadMap(context).containsKey(name.trim())

    /**
     * Replaces {{name}} placeholders. Returns resolved text and any missing token names.
     */
    fun resolvePlaceholders(context: Context, input: String): Pair<String, List<String>> {
        val map = loadMap(context)
        val missing = mutableListOf<String>()
        val matcher = tokenPattern.matcher(input)
        val out = StringBuffer()
        while (matcher.find()) {
            val tokenName = matcher.group(1) ?: continue
            val value = map[tokenName]
            if (value == null) {
                missing.add(tokenName)
                matcher.appendReplacement(out, matcher.group())
            } else {
                matcher.appendReplacement(out, MatcherQuote(value))
            }
        }
        matcher.appendTail(out)
        return out.toString() to missing.distinct()
    }

    /** Redact token values for UI display. */
    fun redactForDisplay(text: String): String {
        val matcher = tokenPattern.matcher(text)
        val out = StringBuffer()
        while (matcher.find()) {
            val tokenName = matcher.group(1) ?: continue
            matcher.appendReplacement(out, "{{$tokenName}}")
        }
        matcher.appendTail(out)
        return out.toString()
    }

    private fun MatcherQuote(value: String): String =
        value.replace("\\", "\\\\").replace("$", "\\$")

    private fun loadMap(context: Context): Map<String, String> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TOKENS, null)
            ?.trim()
            .orEmpty()
        if (raw.isEmpty() || raw == "{}") return emptyMap()
        val decrypted = DeviceSecretCipher.decryptOrMigrate(raw)
        val json = decrypted.value.ifBlank { "{}" }
        val parsed = try {
            val type = object : TypeToken<Map<String, String>>() {}.type
            gson.fromJson<Map<String, String>>(json, type) ?: emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
        if (decrypted.needsMigration && parsed.isNotEmpty()) {
            persist(context, parsed)
        }
        return parsed
    }

    private fun persist(context: Context, map: Map<String, String>) {
        val stored = if (map.isEmpty()) "{}" else DeviceSecretCipher.encrypt(gson.toJson(map))
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(KEY_TOKENS, stored)
        }
    }
}
