package com.app.assistant.domain

/**
 * Strict allowlist of actions that BUBBLY's execution engine can perform.
 * No arbitrary code or untrusted commands outside this allowlist are ever executed.
 */
enum class SupportedActionType(
    val isSensitive: Boolean,
    val defaultRequiresConfirmation: Boolean
) {
    CALL(isSensitive = true, defaultRequiresConfirmation = true),
    SEND_SMS(isSensitive = true, defaultRequiresConfirmation = true),
    SET_ALARM(isSensitive = true, defaultRequiresConfirmation = false),
    SET_REMINDER(isSensitive = true, defaultRequiresConfirmation = false),
    ADD_CALENDAR_EVENT(isSensitive = true, defaultRequiresConfirmation = true),
    OPEN_APP(isSensitive = true, defaultRequiresConfirmation = false),
    OPEN_SETTING(isSensitive = false, defaultRequiresConfirmation = false),
    PLAY_MUSIC(isSensitive = false, defaultRequiresConfirmation = false),
    MEDIA_CONTROL(isSensitive = false, defaultRequiresConfirmation = false),
    GET_WEATHER(isSensitive = false, defaultRequiresConfirmation = false),
    NAVIGATE(isSensitive = true, defaultRequiresConfirmation = false),
    READ_NOTIFICATIONS(isSensitive = true, defaultRequiresConfirmation = false),
    SAVE_MEMORY(isSensitive = true, defaultRequiresConfirmation = false),
    GENERAL_CHAT(isSensitive = false, defaultRequiresConfirmation = false)
}

/**
 * Validated structured intent emitted by the local classifier or AI orchestrator.
 */
data class StructuredIntent(
    val actionType: SupportedActionType,
    val slots: Map<String, String> = emptyMap(),
    val naturalReply: String = "",
    val confidence: Float = 1.0f,
    val source: IntentSource = IntentSource.LOCAL_RULES
)

enum class IntentSource {
    LOCAL_CLASSIFIER,
    LOCAL_RULES,
    LLM_STRUCTURED_TOOL
}
