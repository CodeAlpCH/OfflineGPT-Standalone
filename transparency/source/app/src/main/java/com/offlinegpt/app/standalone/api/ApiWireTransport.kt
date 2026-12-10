package com.offlinegpt.app.standalone.api

/**
 * Which OpenAI-compatible HTTP API this turn uses.
 * Standalone custom endpoints use standard `/v1/chat/completions`.
 */
internal enum class ApiWireTransport {
    CHAT_COMPLETIONS,
    RESPONSES,
}

internal object ApiWireTransportPolicy {
    fun select(
        apiMode: String? = null,
        toolsAttached: Boolean = false,
        thinkingLevel: String? = null,
        toolsWithReasoning: String? = null,
    ): ApiWireTransport {
        val mode = apiMode?.trim()?.lowercase()
        if (mode == "responses") return ApiWireTransport.RESPONSES
        val thinkingOn = !thinkingLevel.isNullOrBlank() &&
            thinkingLevel.trim().lowercase() != "none"
        if (toolsAttached && thinkingOn && (toolsWithReasoning == "none_only" || mode == "either")) {
            return ApiWireTransport.RESPONSES
        }
        return ApiWireTransport.CHAT_COMPLETIONS
    }
}
