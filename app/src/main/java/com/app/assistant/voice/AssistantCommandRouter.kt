package com.app.assistant.voice

import com.app.assistant.ai.AiOrchestrator
import com.app.assistant.ai.LocalIntentRulesEngine
import com.app.assistant.common.AppResult
import com.app.assistant.domain.StructuredIntent
import com.app.assistant.domain.SupportedActionType

/**
 * Deterministic routing outcome before any message can touch chat history or an AI provider.
 */
sealed class CommandRouteDecision {
    data class ActivateWakeWord(
        val matchedPrefix: String,
        val matchMethod: String,
        val confidence: Float
    ) : CommandRouteDecision()

    data class IgnoreEmpty(val reason: String) : CommandRouteDecision()

    data class RunLocalIntent(
        val cleanText: String,
        val intent: StructuredIntent,
        val strippedWakePrefix: String?
    ) : CommandRouteDecision()

    data class NeedsAiOrClassifier(
        val cleanText: String,
        val strippedWakePrefix: String?
    ) : CommandRouteDecision()
}

/**
 * Single authoritative routing layer shared by [com.app.assistant.viewmodel.MainViewModel] and
 * integration tests.
 *
 * Guarantees:
 * - Bare wake phrases return [CommandRouteDecision.ActivateWakeWord] and NEVER enter chat history
 *   or touch any AI provider.
 * - Combined wake phrase + command strips ONLY the wake prefix and routes the remainder cleanly.
 * - Local intents run with zero AI provider or API key requirement.
 * - Security authorization / confirmation remain completely independent downstream gates.
 */
object AssistantCommandRouter {

    private const val LOCAL_FAST_PATH_CONFIDENCE = 0.85f

    fun route(
        rawInput: String,
        hasActiveLockState: Boolean,
        hasAttachments: Boolean = false,
        previousIntent: StructuredIntent? = null
    ): CommandRouteDecision {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty() && !hasAttachments) {
            return CommandRouteDecision.IgnoreEmpty("empty_input")
        }

        if (!hasActiveLockState && !hasAttachments) {
            when (val wake = WakePhraseDetector.analyze(trimmed)) {
                is WakePhraseResult.BareWakePhrase -> {
                    return CommandRouteDecision.ActivateWakeWord(
                        matchedPrefix = wake.matchedPrefix,
                        matchMethod = wake.matchMethod,
                        confidence = wake.confidence
                    )
                }
                is WakePhraseResult.WakePhraseWithCommand -> {
                    val command = wake.command
                    val local = LocalIntentRulesEngine.classify(command, previousIntent)
                    return if (local.actionType != SupportedActionType.GENERAL_CHAT &&
                        local.confidence >= LOCAL_FAST_PATH_CONFIDENCE
                    ) {
                        CommandRouteDecision.RunLocalIntent(
                            cleanText = command,
                            intent = local,
                            strippedWakePrefix = wake.matchedPrefix
                        )
                    } else {
                        CommandRouteDecision.NeedsAiOrClassifier(
                            cleanText = command,
                            strippedWakePrefix = wake.matchedPrefix
                        )
                    }
                }
                is WakePhraseResult.NoMatch -> Unit
            }
        }

        val local = LocalIntentRulesEngine.classify(trimmed, previousIntent)
        return if (local.actionType != SupportedActionType.GENERAL_CHAT &&
            local.confidence >= LOCAL_FAST_PATH_CONFIDENCE
        ) {
            CommandRouteDecision.RunLocalIntent(
                cleanText = trimmed,
                intent = local,
                strippedWakePrefix = null
            )
        } else {
            CommandRouteDecision.NeedsAiOrClassifier(
                cleanText = trimmed,
                strippedWakePrefix = null
            )
        }
    }

    /**
     * End-to-end pure-Kotlin execution helper used for routing verification tests.
     */
    suspend fun routeAndPlan(
        rawInput: String,
        orchestrator: AiOrchestrator,
        hasActiveLockState: Boolean = false,
        hasAttachments: Boolean = false,
        previousIntent: StructuredIntent? = null,
        isOnline: Boolean = true
    ): Pair<CommandRouteDecision, AppResult<StructuredIntent>?> {
        val decision = route(rawInput, hasActiveLockState, hasAttachments, previousIntent)
        return when (decision) {
            is CommandRouteDecision.ActivateWakeWord,
            is CommandRouteDecision.IgnoreEmpty -> decision to null
            is CommandRouteDecision.RunLocalIntent -> decision to AppResult.Success(decision.intent)
            is CommandRouteDecision.NeedsAiOrClassifier -> {
                val res = orchestrator.planIntent(
                    userInput = decision.cleanText,
                    previousIntent = previousIntent,
                    isOnline = isOnline
                )
                decision to res
            }
        }
    }
}
