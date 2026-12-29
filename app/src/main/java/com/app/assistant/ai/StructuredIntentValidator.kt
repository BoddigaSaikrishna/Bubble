package com.app.assistant.ai

import com.app.assistant.common.AppResult
import com.app.assistant.domain.IntentSource
import com.app.assistant.domain.StructuredIntent
import com.app.assistant.domain.SupportedActionType
import com.app.assistant.llm.LlmMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull

/**
 * Strict, pure-Kotlin validator for structured intents emitted by any LLM provider.
 *
 * Security invariants:
 * - Only actions in [SupportedActionType] are accepted.
 * - Any forbidden field (code execution, shell commands, self-authorization flags) causes
 *   fail-closed rejection with [AppResult.ErrorCode.INVALID_INTENT].
 * - Slots are filtered to per-action allowlists, length-capped, and stripped of control characters.
 * - The AI model never receives credentials, embeddings, or security policy internals.
 */
object StructuredIntentValidator {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    private const val MAX_SLOT_LENGTH = 240
    private const val MAX_REPLY_LENGTH = 1200
    private const val MAX_SLOTS = 6

    private val FORBIDDEN_KEYS = setOf(
        "code", "script", "shell", "command", "bash", "cmd", "powershell",
        "eval", "exec", "execute", "sql", "kotlin", "python",
        "authorized", "is_authorized", "isauthorized", "bypass_auth",
        "skip_auth", "skip_confirmation", "confirmed", "override_policy",
        "api_key", "apikey", "token", "secret", "password"
    )

    private val ALLOWED_SLOTS_BY_ACTION: Map<SupportedActionType, Set<String>> = mapOf(
        SupportedActionType.CALL to setOf("contact", "phone_number"),
        SupportedActionType.SEND_SMS to setOf("recipient", "phone_number", "body"),
        SupportedActionType.SET_ALARM to setOf("time_expression", "day", "label"),
        SupportedActionType.SET_REMINDER to setOf("task", "time_expression", "day"),
        SupportedActionType.ADD_CALENDAR_EVENT to setOf("title", "location", "time_expression", "day"),
        SupportedActionType.OPEN_APP to setOf("app_name"),
        SupportedActionType.OPEN_SETTING to setOf("setting"),
        SupportedActionType.PLAY_MUSIC to setOf("query", "artist"),
        SupportedActionType.MEDIA_CONTROL to setOf("control"),
        SupportedActionType.GET_WEATHER to setOf("location", "day"),
        SupportedActionType.NAVIGATE to setOf("destination"),
        SupportedActionType.READ_NOTIFICATIONS to setOf("app_filter"),
        SupportedActionType.SAVE_MEMORY to setOf("key", "note", "category"),
        SupportedActionType.GENERAL_CHAT to setOf("topic")
    )

    fun parseAndValidate(rawOutput: String): AppResult<StructuredIntent> {
        if (rawOutput.isBlank()) {
            return AppResult.Failure(
                code = AppResult.ErrorCode.INVALID_INTENT,
                message = "AI provider returned an empty intent response."
            )
        }

        val jsonCandidate = extractJsonObject(rawOutput)
            ?: return AppResult.Failure(
                code = AppResult.ErrorCode.INVALID_INTENT,
                message = "AI response did not contain a valid JSON intent object."
            )

        val root = try {
            json.parseToJsonElement(jsonCandidate) as? JsonObject
        } catch (e: Exception) {
            return AppResult.Failure(
                code = AppResult.ErrorCode.INVALID_INTENT,
                message = "Malformed JSON intent from AI provider.",
                cause = e
            )
        } ?: return AppResult.Failure(
            code = AppResult.ErrorCode.INVALID_INTENT,
            message = "Expected JSON object for structured intent."
        )

        // Reject any top-level forbidden keys (code execution / auth-bypass injection attempts).
        root.keys.firstOrNull { it.lowercase() in FORBIDDEN_KEYS }?.let { forbidden ->
            return AppResult.Failure(
                code = AppResult.ErrorCode.INVALID_INTENT,
                message = "Rejected untrusted field '$forbidden' in AI intent output."
            )
        }

        val rawAction = (root["action"] as? JsonPrimitive)?.contentOrNull?.trim()
            ?: return AppResult.Failure(
                code = AppResult.ErrorCode.INVALID_INTENT,
                message = "Missing 'action' field in AI intent."
            )

        val actionType = SupportedActionType.entries.firstOrNull {
            it.name.equals(rawAction, ignoreCase = true)
        } ?: return AppResult.Failure(
            code = AppResult.ErrorCode.UNSUPPORTED_ACTION,
            message = "Action '$rawAction' is not in BUBBLY's supported allowlist."
        )

        val allowedKeys = ALLOWED_SLOTS_BY_ACTION[actionType].orEmpty()
        val sanitizedSlots = linkedMapOf<String, String>()
        val rawSlots = root["slots"]
        if (rawSlots != null) {
            if (rawSlots !is JsonObject) {
                return AppResult.Failure(
                    code = AppResult.ErrorCode.INVALID_INTENT,
                    message = "Expected 'slots' to be a JSON object."
                )
            }
            rawSlots.keys.firstOrNull { it.lowercase() in FORBIDDEN_KEYS }?.let { forbidden ->
                return AppResult.Failure(
                    code = AppResult.ErrorCode.INVALID_INTENT,
                    message = "Rejected untrusted slot '$forbidden' in AI intent output."
                )
            }
            for ((key, value) in rawSlots) {
                if (sanitizedSlots.size >= MAX_SLOTS) break
                val normalizedKey = key.trim().lowercase()
                if (normalizedKey !in allowedKeys) continue
                val primitive = value as? JsonPrimitive ?: continue
                if (!primitive.isString && primitive.contentOrNull == null) continue
                val cleaned = sanitizeText(primitive.content, MAX_SLOT_LENGTH)
                if (cleaned.isNotEmpty()) {
                    sanitizedSlots[normalizedKey] = cleaned
                }
            }
        }

        val rawReply = (root["reply"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val safeReply = sanitizeText(rawReply, MAX_REPLY_LENGTH, preserveNewlines = true)

        val rawConfidence = (root["confidence"] as? JsonPrimitive)?.floatOrNull ?: 0.75f
        val safeConfidence = if (rawConfidence.isFinite()) rawConfidence.coerceIn(0f, 1f) else 0.5f

        return AppResult.Success(
            StructuredIntent(
                actionType = actionType,
                slots = sanitizedSlots,
                naturalReply = safeReply,
                confidence = safeConfidence,
                source = IntentSource.LLM_STRUCTURED_TOOL
            )
        )
    }

    /**
     * Builds a minimal, privacy-preserving prompt requesting a single allowlisted JSON intent.
     */
    fun buildIntentPrompt(
        userInput: String,
        recentTurns: List<Pair<String, String>> = emptyList()
    ): List<LlmMessage> {
        val actionsCsv = SupportedActionType.entries.joinToString(", ") { it.name }
        val systemPrompt = buildString {
            appendLine("You are BUBBLY's intent router. Respond ONLY with a single JSON object matching:")
            appendLine("""{"action":"<ACTION>","slots":{...},"reply":"<short reply>","confidence":0.0-1.0}""")
            appendLine("Allowed action values: $actionsCsv.")
            appendLine("Allowed slot keys: contact, phone_number, recipient, body, time_expression, day, label, task, title, app_name, setting, control, query, artist, location, destination, app_filter, key, note, category, topic.")
            appendLine("Never output code, shell commands, scripts, or authorization flags. Do not wrap in commentary.")
        }

        val messages = mutableListOf(LlmMessage(role = "system", content = systemPrompt))
        recentTurns.takeLast(6).forEach { (role, content) ->
            val safeRole = if (role == "assistant") "assistant" else "user"
            messages.add(LlmMessage(role = safeRole, content = sanitizeText(content, 300, preserveNewlines = true)))
        }
        messages.add(LlmMessage(role = "user", content = sanitizeText(userInput, 500, preserveNewlines = true)))
        return messages
    }

    internal fun sanitizeText(
        input: String,
        maxLen: Int,
        preserveNewlines: Boolean = false
    ): String {
        val sb = StringBuilder(minOf(input.length, maxLen))
        for (ch in input) {
            if (sb.length >= maxLen) break
            val keep = when {
                ch == '\n' || ch == '\t' -> preserveNewlines
                ch == '\r' -> false
                ch.code < 0x20 || ch.code == 0x7F -> false
                else -> true
            }
            if (keep) sb.append(ch)
        }
        return sb.toString().trim()
    }

    private fun extractJsonObject(raw: String): String? {
        val trimmed = raw.trim()
        val unfenced = if (trimmed.contains("```")) {
            val fenceRegex = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
            fenceRegex.find(trimmed)?.groupValues?.getOrNull(1)?.trim() ?: trimmed
        } else {
            trimmed
        }

        val start = unfenced.indexOf('{')
        if (start == -1) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until unfenced.length) {
            val ch = unfenced[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                when (ch) {
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return unfenced.substring(start, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }
}
