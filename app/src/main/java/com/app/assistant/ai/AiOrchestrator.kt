package com.app.assistant.ai

import com.app.assistant.common.AppResult
import com.app.assistant.common.RedactingLogger
import com.app.assistant.domain.IntentSource
import com.app.assistant.domain.StructuredIntent
import com.app.assistant.domain.SupportedActionType
import com.app.assistant.llm.LlmMessage
import com.app.assistant.usecase.GetAiResponseUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Provider-independent AI text backend interface so intent planning and chat orchestration
 * can be unit-tested or swapped independently of HTTP adapters.
 */
interface AiTextProvider {
    fun isConfigured(): Boolean
    suspend fun complete(messages: List<LlmMessage>): String?
    fun stream(messages: List<LlmMessage>): Flow<String>
}

/**
 * Adapter bridging [AiTextProvider] to the existing multi-provider [GetAiResponseUseCase]
 * (Groq, OpenAI, OpenRouter, DeepSeek, Ollama, Gemini, Anthropic, Custom).
 */
class UseCaseAiTextProvider(
    private val getAiResponseUseCase: GetAiResponseUseCase
) : AiTextProvider {
    override fun isConfigured(): Boolean = getAiResponseUseCase.hasConfiguredProvider()
    override suspend fun complete(messages: List<LlmMessage>): String? = getAiResponseUseCase.execute(messages)
    override fun stream(messages: List<LlmMessage>): Flow<String> = getAiResponseUseCase.executeStream(messages)
}

/**
 * Provider-independent AI orchestrator:
 * 1. Resolves clear local commands offline via [LocalIntentRulesEngine] first (fast, private, works offline).
 * 2. Escalates ambiguous inputs to the configured LLM provider with strict JSON validation via
 *    [StructuredIntentValidator] (zero arbitrary code execution, strict allowlist).
 * 3. Falls back safely to local rules / GENERAL_CHAT with clear errors when offline or unconfigured.
 */
class AiOrchestrator(
    private val provider: AiTextProvider
) {
    fun isProviderConfigured(): Boolean = provider.isConfigured()

    suspend fun planIntent(
        userInput: String,
        recentTurns: List<Pair<String, String>> = emptyList(),
        previousIntent: StructuredIntent? = null,
        isOnline: Boolean = true
    ): AppResult<StructuredIntent> {
        if (LocalIntentRulesEngine.isBareWakePhrase(userInput)) {
            RedactingLogger.i(TAG, "planIntent: bare wake phrase intercepted (skipping LLM).")
            return AppResult.Success(
                StructuredIntent(
                    actionType = SupportedActionType.GENERAL_CHAT,
                    confidence = 1.0f,
                    source = IntentSource.LOCAL_RULES,
                    naturalReply = ""
                )
            )
        }
        val local = LocalIntentRulesEngine.classify(userInput, previousIntent)
        if (local.actionType != SupportedActionType.GENERAL_CHAT && local.confidence >= LOCAL_FAST_PATH_CONFIDENCE) {
            return AppResult.Success(local)
        }

        if (!isOnline) {
            return AppResult.Success(
                local.copy(
                    naturalReply = "You appear to be offline. Local phone commands are still available."
                )
            )
        }

        if (!provider.isConfigured()) {
            return AppResult.Success(
                local.copy(
                    naturalReply = "No AI provider key or local endpoint is configured yet. Local phone commands still work."
                )
            )
        }

        return try {
            RedactingLogger.i(TAG, "planIntent: invoking provider.complete() for ambiguous input.")
            val prompt = StructuredIntentValidator.buildIntentPrompt(userInput, recentTurns)
            val raw = provider.complete(prompt).orEmpty()
            when (val validated = StructuredIntentValidator.parseAndValidate(raw)) {
                is AppResult.Success -> AppResult.Success(validated.data)
                is AppResult.Failure -> {
                    RedactingLogger.w(TAG, "Discarded invalid LLM intent (${validated.code}): ${validated.message}")
                    AppResult.Success(
                        StructuredIntent(
                            actionType = SupportedActionType.GENERAL_CHAT,
                            confidence = 0.5f,
                            source = IntentSource.LOCAL_RULES
                        )
                    )
                }
            }
        } catch (e: Exception) {
            val mapped = mapProviderError(e)
            RedactingLogger.e(TAG, "AI intent planning failed: ${mapped.message}", e)
            mapped
        }
    }

    fun streamReply(messages: List<LlmMessage>): Flow<String> {
        if (!provider.isConfigured()) {
            RedactingLogger.i(TAG, "streamReply: no AI provider configured.")
            return flow {
                emit("No AI provider is configured yet. Open AI Provider Settings to add an API key or local Ollama endpoint. Local commands like alarms, navigation, weather, and calls still work.")
            }
        }
        return provider.stream(messages).catch { err ->
            val mapped = mapProviderError(err)
            RedactingLogger.e(TAG, "Streaming failed: ${mapped.message}", err)
            emit(mapped.message)
        }
    }

    companion object {
        private const val TAG = "AiOrchestrator"
        private const val LOCAL_FAST_PATH_CONFIDENCE = 0.85f

        fun mapProviderError(error: Throwable): AppResult.Failure {
            val msg = error.message.orEmpty()
            return when {
                error is UnknownHostException -> AppResult.Failure(
                    code = AppResult.ErrorCode.NETWORK_UNAVAILABLE,
                    message = "Device appears offline. Check your connection — local commands still work.",
                    cause = error
                )
                error is SocketTimeoutException -> AppResult.Failure(
                    code = AppResult.ErrorCode.AI_PROVIDER_ERROR,
                    message = "AI provider timed out. Please try again or switch providers in settings.",
                    cause = error
                )
                msg.contains("401") || msg.contains("403") -> AppResult.Failure(
                    code = AppResult.ErrorCode.AI_PROVIDER_ERROR,
                    message = "AI provider rejected credentials (401/403). Verify your API key in AI Provider Settings.",
                    cause = error
                )
                msg.contains("429") -> AppResult.Failure(
                    code = AppResult.ErrorCode.AI_PROVIDER_ERROR,
                    message = "AI provider rate limit reached (429). Please wait briefly and try again.",
                    cause = error
                )
                else -> AppResult.Failure(
                    code = AppResult.ErrorCode.AI_PROVIDER_ERROR,
                    message = "Unable to reach the configured AI provider right now. Local commands remain available.",
                    cause = error
                )
            }
        }
    }
}
