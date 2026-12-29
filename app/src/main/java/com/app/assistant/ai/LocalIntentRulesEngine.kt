package com.app.assistant.ai

import com.app.assistant.domain.IntentSource
import com.app.assistant.domain.StructuredIntent
import com.app.assistant.domain.SupportedActionType

/**
 * Deterministic, offline-first intent parser for core BUBBLY voice commands.
 * Runs locally with zero network latency and zero external data exposure.
 *
 * Security note: outputs draft intents only; all sensitive actions still pass through
 * Phase 5 owner voice / BiometricPrompt authorization and explicit confirmation.
 */
object LocalIntentRulesEngine {

    // Wake-phrase prefix stripping and bare wake-phrase detection are delegated to WakePhraseDetector
    // (single source of truth with bounded English/en-IN phonetic matching and context safety).

    private val questionPrefix = Regex(
        "^(?:what\\s+is|what\\s+are|who\\s+is|why\\s+|how\\s+does|how\\s+do\\s+i|explain\\s+|define\\s+|tell\\s+me\\s+about\\s+)",
        RegexOption.IGNORE_CASE
    )

    private val callRegex = Regex(
        "^(?:please\\s+)?(?:call|phone|ring|dial)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val smsSayingRegex = Regex(
        "^(?:please\\s+)?(?:send\\s+(?:an?\\s+)?(?:sms|message|text)(?:\\s+to)?\\s+|send\\s+|text\\s+|message\\s+|sms\\s+)(.+?)\\s+(?:a\\s+(?:message|text|sms)\\s+)?(?:saying|that\\s+says?|telling\\s+(?:him|her|them))\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val smsColonRegex = Regex(
        "^(?:please\\s+)?(?:send\\s+(?:an?\\s+)?(?:sms|message|text)\\s+to|text|message|sms)\\s+([^:]+):\\s*(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val smsSimpleRegex = Regex(
        "^(?:please\\s+)?(?:send\\s+(.+?)\\s+a\\s+(?:message|text|sms)|send\\s+(?:an?\\s+)?(?:sms|message|text)\\s+to\\s+(.+))$",
        RegexOption.IGNORE_CASE
    )

    private val openAppRegex = Regex(
        "^(?:please\\s+)?(?:open|launch|start)\\s+(?:the\\s+)?(?:app\\s+)?([A-Za-z0-9][A-Za-z0-9 ._+-]{1,40})$",
        RegexOption.IGNORE_CASE
    )

    private val alarmRegex = Regex(
        "^(?:please\\s+)?(?:set\\s+(?:an?\\s+)?alarm(?:\\s+for|\\s+at)?\\s+(.+)|wake\\s+me(?:\\s+up)?\\s+(?:at|for)\\s+(.+)|alarm\\s+(?:for\\s+|at\\s+)?(.+))$",
        RegexOption.IGNORE_CASE
    )

    private val reminderRegex = Regex(
        "^(?:please\\s+)?(?:remind\\s+me\\s+(?:to\\s+)?(.+?)(?:\\s+(?:at|on|in|for)\\s+(.+))?|set\\s+(?:a\\s+)?reminder\\s+(?:to\\s+)?(.+?)(?:\\s+(?:at|on|in|for)\\s+(.+))?)$",
        RegexOption.IGNORE_CASE
    )

    private val navigateRegex = Regex(
        "^(?:please\\s+)?(?:navigate\\s+to|directions\\s+to|take\\s+me\\s+to|route\\s+to|go\\s+to)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val weatherRegex = Regex(
        "\\b(?:weather|temperature|forecast|rain(?:ing)?|sunny|cloudy|umbrella)\\b",
        RegexOption.IGNORE_CASE
    )

    private val weatherLocationRegex = Regex(
        "\\b(?:in|at|for)\\s+([A-Za-z][A-Za-z\\s]{1,35})(?:\\s+(?:today|tomorrow|now))?\\??$",
        RegexOption.IGNORE_CASE
    )

    private val musicRegex = Regex(
        "^(?:please\\s+)?(?:play|put\\s+on)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val mediaControlRegex = Regex(
        "^(?:please\\s+)?(pause|resume|unpause|next|skip|previous|prev|stop)(?:\\s+(?:the\\s+)?(?:music|song|track|audio|media|playback))?$",
        RegexOption.IGNORE_CASE
    )

    private val openSettingRegex = Regex(
        "^(?:please\\s+)?(?:open|show|go\\s+to)\\s+(?:the\\s+)?([A-Za-z][A-Za-z\\s-]{1,25}?)\\s+settings?(?:\\s+panel)?$",
        RegexOption.IGNORE_CASE
    )

    private val calendarEventRegex = Regex(
        "^(?:please\\s+)?(?:add|create|schedule)\\s+(?:a\\s+)?(?:calendar\\s+event|event|meeting|appointment)(?:\\s+called|\\s+titled|\\s+for)?\\s+(.+?)(?:\\s+(?:on|at)\\s+(.+))?$",
        RegexOption.IGNORE_CASE
    )

    private val readNotificationsRegex = Regex(
        "^(?:please\\s+)?(?:read|show|check|get|list)\\s+(?:my\\s+)?(?:recent\\s+|new\\s+|unread\\s+)?notifications?(?:\\s+from\\s+(.+))?$",
        RegexOption.IGNORE_CASE
    )

    private val saveMemoryRegex = Regex(
        "^(?:please\\s+)?(?:remember\\s+(?:that\\s+)?|save\\s+(?:a\\s+)?(?:note|memory|preference)(?:\\s+that)?\\s+)(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val pronounSet = setOf("him", "her", "them", "that contact", "that person")

    fun classify(
        rawInput: String,
        previousIntent: StructuredIntent? = null
    ): StructuredIntent {
        val cleaned = stripWakeWord(rawInput)
        if (cleaned.isEmpty()) {
            return StructuredIntent(
                actionType = SupportedActionType.GENERAL_CHAT,
                confidence = 0.2f,
                source = IntentSource.LOCAL_RULES
            )
        }

        // Read notifications
        readNotificationsRegex.matchEntire(cleaned.trimEnd('.', '?', '!'))?.let { m ->
            val appFilter = m.groupValues[1].trim()
            val slots = if (appFilter.isNotEmpty()) mapOf("app_filter" to appFilter) else emptyMap()
            return StructuredIntent(
                actionType = SupportedActionType.READ_NOTIFICATIONS,
                slots = slots,
                confidence = 0.94f,
                source = IntentSource.LOCAL_RULES
            )
        }

        // Save memory / preference note
        saveMemoryRegex.matchEntire(cleaned.trimEnd('.'))?.let { m ->
            val note = m.groupValues[1].trim()
            if (note.isNotEmpty()) {
                return StructuredIntent(
                    actionType = SupportedActionType.SAVE_MEMORY,
                    slots = mapOf("note" to note),
                    confidence = 0.92f,
                    source = IntentSource.LOCAL_RULES
                )
            }
        }

        // SMS (must run BEFORE reminder/call so "send Leela a message saying..." matches cleanly)
        val noTrailPunct = cleaned.trimEnd('.', '!', '?')
        smsSayingRegex.matchEntire(noTrailPunct)?.let { m ->
            val recipient = resolvePronounRecipient(cleanRecipient(m.groupValues[1]), previousIntent)
            val body = m.groupValues[2].trim()
            if (recipient.isNotEmpty() && body.isNotEmpty()) {
                return StructuredIntent(
                    actionType = SupportedActionType.SEND_SMS,
                    slots = mapOf("recipient" to recipient, "body" to body),
                    confidence = 0.94f,
                    source = IntentSource.LOCAL_RULES
                )
            }
        }

        smsColonRegex.matchEntire(cleaned)?.let { m ->
            val recipient = resolvePronounRecipient(cleanRecipient(m.groupValues[1]), previousIntent)
            val body = m.groupValues[2].trim()
            if (recipient.isNotEmpty() && body.isNotEmpty()) {
                return StructuredIntent(
                    actionType = SupportedActionType.SEND_SMS,
                    slots = mapOf("recipient" to recipient, "body" to body),
                    confidence = 0.93f,
                    source = IntentSource.LOCAL_RULES
                )
            }
        }

        smsSimpleRegex.matchEntire(noTrailPunct)?.let { m ->
            val rawRecipient = m.groupValues[1].ifBlank { m.groupValues[2] }
            val recipient = resolvePronounRecipient(cleanRecipient(rawRecipient), previousIntent)
            if (recipient.isNotEmpty()) {
                return StructuredIntent(
                    actionType = SupportedActionType.SEND_SMS,
                    slots = mapOf("recipient" to recipient),
                    confidence = 0.88f,
                    source = IntentSource.LOCAL_RULES
                )
            }
        }

        // Do not hijack informational questions like "what is a phone call?" or "explain weather"
        if (questionPrefix.containsMatchIn(cleaned) && !weatherRegex.containsMatchIn(cleaned)) {
            return StructuredIntent(
                actionType = SupportedActionType.GENERAL_CHAT,
                confidence = 0.5f,
                source = IntentSource.LOCAL_RULES
            )
        }

        // Call contact
        callRegex.matchEntire(noTrailPunct)?.let { m ->
            val target = resolvePronounRecipient(m.groupValues[1].trim(), previousIntent)
            if (target.isNotEmpty() && !target.equals("it", true)) {
                return StructuredIntent(
                    actionType = SupportedActionType.CALL,
                    slots = mapOf("contact" to target),
                    confidence = 0.93f,
                    source = IntentSource.LOCAL_RULES
                )
            }
        }

        // Set alarm
        alarmRegex.matchEntire(noTrailPunct)?.let { m ->
            val timeExpr = listOf(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                .firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            return StructuredIntent(
                actionType = SupportedActionType.SET_ALARM,
                slots = if (timeExpr.isNotEmpty()) mapOf("time_expression" to timeExpr) else emptyMap(),
                confidence = 0.93f,
                source = IntentSource.LOCAL_RULES
            )
        }

        // Set reminder
        reminderRegex.matchEntire(noTrailPunct)?.let { m ->
            val task = m.groupValues[1].ifBlank { m.groupValues[3] }.trim()
            val timeExpr = m.groupValues[2].ifBlank { m.groupValues[4] }.trim()
            val slots = buildMap {
                if (task.isNotEmpty()) put("task", task)
                if (timeExpr.isNotEmpty()) put("time_expression", timeExpr)
            }
            if (slots.isNotEmpty()) {
                return StructuredIntent(
                    actionType = SupportedActionType.SET_REMINDER,
                    slots = slots,
                    confidence = 0.92f,
                    source = IntentSource.LOCAL_RULES
                )
            }
        }

        // Navigate
        navigateRegex.matchEntire(noTrailPunct)?.let { m ->
            val dest = m.groupValues[1].trim()
            if (dest.isNotEmpty()) {
                return StructuredIntent(
                    actionType = SupportedActionType.NAVIGATE,
                    slots = mapOf("destination" to dest),
                    confidence = 0.93f,
                    source = IntentSource.LOCAL_RULES
                )
            }
        }

        // Open supported Android Settings panel (checked BEFORE OPEN_APP so "open wifi settings" routes cleanly)
        openSettingRegex.matchEntire(noTrailPunct)?.let { m ->
            val setting = m.groupValues[1].trim()
            if (com.app.assistant.integrations.DeviceIntegrationHelper.resolveSettingsAction(setting) != null) {
                return StructuredIntent(
                    actionType = SupportedActionType.OPEN_SETTING,
                    slots = mapOf("setting" to setting),
                    confidence = 0.93f,
                    source = IntentSource.LOCAL_RULES
                )
            }
        }

        // Calendar event draft
        calendarEventRegex.matchEntire(noTrailPunct)?.let { m ->
            val title = m.groupValues[1].trim()
            val timeExpr = m.groupValues[2].trim()
            if (title.isNotEmpty()) {
                val slots = buildMap {
                    put("title", title)
                    if (timeExpr.isNotEmpty()) put("time_expression", timeExpr)
                }
                return StructuredIntent(
                    actionType = SupportedActionType.ADD_CALENDAR_EVENT,
                    slots = slots,
                    confidence = 0.91f,
                    source = IntentSource.LOCAL_RULES
                )
            }
        }

        // Media transport controls (pause, resume, next, previous, stop)
        mediaControlRegex.matchEntire(noTrailPunct)?.let { m ->
            val control = m.groupValues[1].trim().lowercase()
            if (com.app.assistant.integrations.DeviceIntegrationHelper.resolveMediaControlKey(control) != null) {
                return StructuredIntent(
                    actionType = SupportedActionType.MEDIA_CONTROL,
                    slots = mapOf("control" to control),
                    confidence = 0.92f,
                    source = IntentSource.LOCAL_RULES
                )
            }
        }

        // Open app
        openAppRegex.matchEntire(noTrailPunct)?.let { m ->
            val app = m.groupValues[1].trim()
            if (app.isNotEmpty() && !app.equals("door", true) && !app.equals("mind", true)) {
                return StructuredIntent(
                    actionType = SupportedActionType.OPEN_APP,
                    slots = mapOf("app_name" to app),
                    confidence = 0.91f,
                    source = IntentSource.LOCAL_RULES
                )
            }
        }

        // Weather
        if (weatherRegex.containsMatchIn(cleaned) && !cleaned.lowercase().startsWith("explain ")) {
            val location = weatherLocationRegex.find(cleaned)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val slots = if (location.isNotEmpty()) mapOf("location" to location) else emptyMap()
            return StructuredIntent(
                actionType = SupportedActionType.GET_WEATHER,
                slots = slots,
                confidence = 0.90f,
                source = IntentSource.LOCAL_RULES
            )
        }

        // Music
        musicRegex.matchEntire(noTrailPunct)?.let { m ->
            val query = m.groupValues[1].trim()
            if (query.isNotEmpty()) {
                return StructuredIntent(
                    actionType = SupportedActionType.PLAY_MUSIC,
                    slots = mapOf("query" to query),
                    confidence = 0.89f,
                    source = IntentSource.LOCAL_RULES
                )
            }
        }

        return StructuredIntent(
            actionType = SupportedActionType.GENERAL_CHAT,
            confidence = 0.4f,
            source = IntentSource.LOCAL_RULES
        )
    }

    fun stripWakeWord(raw: String): String =
        com.app.assistant.voice.WakePhraseDetector.stripWakePrefix(raw)

    /**
     * True when the utterance contains only a wake phrase with no command or question attached.
     * Never submit this to the LLM.
     */
    fun isBareWakePhrase(rawInput: String): Boolean =
        com.app.assistant.voice.WakePhraseDetector.isBareWakePhrase(rawInput)

    private fun cleanRecipient(raw: String): String {
        return raw.trim()
            .removePrefix("to ")
            .removeSuffix(" a")
            .trim()
    }

    private fun resolvePronounRecipient(raw: String, previousIntent: StructuredIntent?): String {
        if (raw.lowercase() !in pronounSet || previousIntent == null) return raw
        return previousIntent.slots["contact"]
            ?: previousIntent.slots["recipient"]
            ?: raw
    }
}
