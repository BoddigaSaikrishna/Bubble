package com.app.assistant.usecase

import com.app.assistant.BuildConfig
import com.app.assistant.ai.AiProviderFailoverPlanner
import com.app.assistant.ai.LlmCallException
import com.app.assistant.ai.LlmFailureKind
import com.app.assistant.ai.ProviderConfigEvaluator
import com.app.assistant.common.RedactingLogger
import com.app.assistant.llm.FlexibleLlmAdapter
import com.app.assistant.llm.LlmConfig
import com.app.assistant.llm.LlmMessage
import com.app.assistant.llm.LlmProvider
import com.app.assistant.repository.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient

/**
 * Resolved configuration for a single user-configured LLM provider.
 */
data class ResolvedProviderTarget(
    val provider: LlmProvider,
    val apiKey: String,
    val model: String,
    val config: LlmConfig,
    val isLocalOnly: Boolean,
    val useLocalCleartextClient: Boolean
)

/**
 * Abstraction for executing a single provider request so failover, timeout, and cancellation
 * logic can be JVM unit-tested without live HTTP endpoints or Android SharedPreferences.
 */
interface LlmTargetExecutor {
    suspend fun complete(
        target: ResolvedProviderTarget,
        systemContext: String,
        messages: List<LlmMessage>
    ): String?

    fun stream(
        target: ResolvedProviderTarget,
        systemContext: String,
        messages: List<LlmMessage>
    ): Flow<String>
}

class GetAiResponseUseCase(
    private val settingsRepository: SettingsRepository?,
    private val client: OkHttpClient,
    private val customClient: OkHttpClient = client,
    private val targetProviderOverride: (() -> List<ResolvedProviderTarget>)? = null,
    private val executorOverride: LlmTargetExecutor? = null
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val defaultExecutor = object : LlmTargetExecutor {
        override suspend fun complete(
            target: ResolvedProviderTarget,
            systemContext: String,
            messages: List<LlmMessage>
        ): String? {
            val httpClient = if (target.useLocalCleartextClient) customClient else client
            return FlexibleLlmAdapter(
                client = httpClient,
                apiKey = target.apiKey,
                model = target.model,
                config = target.config,
                provider = target.provider
            ).generateResponseOrThrow(systemContext, messages)
        }

        override fun stream(
            target: ResolvedProviderTarget,
            systemContext: String,
            messages: List<LlmMessage>
        ): Flow<String> {
            val httpClient = if (target.useLocalCleartextClient) customClient else client
            return FlexibleLlmAdapter(
                client = httpClient,
                apiKey = target.apiKey,
                model = target.model,
                config = target.config,
                provider = target.provider
            ).generateResponseStreamOrThrow(systemContext, messages)
        }
    }

    private val executor: LlmTargetExecutor
        get() = executorOverride ?: defaultExecutor

    fun getPrimaryTargetInfo(): Pair<String, Boolean> {
        val primary = getCandidateTargets().firstOrNull()
        if (primary != null) {
            return primary.provider.displayName to primary.isLocalOnly
        }
        val repo = settingsRepository ?: return "AI Provider" to false
        val selected = parseProvider(repo.getLlmProvider())
        val isLocal = ProviderConfigEvaluator.isLocalOnlyProvider(
            provider = selected,
            ollamaUrl = repo.getOllamaUrl(),
            customUrl = repo.getLlmCustomUrl()
        )
        return selected.displayName to isLocal
    }

    fun isPrimaryTargetLocalOnly(): Boolean = getPrimaryTargetInfo().second

    fun getConfiguredProviders(): List<LlmProvider> {
        if (targetProviderOverride != null) {
            return targetProviderOverride.invoke().map { it.provider }
        }
        val repo = settingsRepository ?: return emptyList()
        val selected = parseProvider(repo.getLlmProvider())
        val ollamaUrl = repo.getOllamaUrl()
        val customUrl = repo.getLlmCustomUrl()
        return LlmProvider.entries.filter { candidate ->
            val key = resolveApiKey(repo, candidate)
            val model = if (candidate == selected) {
                repo.getLlmModel().ifBlank { candidate.defaultModel }
            } else {
                candidate.defaultModel
            }
            ProviderConfigEvaluator.isProviderConfigured(
                provider = candidate,
                apiKey = key,
                model = model,
                ollamaUrl = ollamaUrl,
                customUrl = customUrl
            )
        }
    }

    fun hasConfiguredProvider(): Boolean = getCandidateTargets().isNotEmpty()

    suspend fun execute(messages: List<LlmMessage>): String? {
        val candidates = getCandidateTargets()
        if (candidates.isEmpty()) {
            return NO_PROVIDER_MESSAGE
        }
        val systemContext = messages.find { it.role == "system" }?.content ?: ""
        var lastError: LlmCallException? = null

        for ((index, target) in candidates.withIndex()) {
            try {
                if (index > 0) {
                    RedactingLogger.w(
                        TAG,
                        "Failover attempt #${index + 1}: trying configured provider=${target.provider.name}"
                    )
                }
                return executor.complete(target, systemContext, messages)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: LlmCallException) {
                lastError = e
                val hasMore = index < candidates.lastIndex
                if (!hasMore || !AiProviderFailoverPlanner.isFailoverEligible(e.kind)) {
                    RedactingLogger.e(
                        TAG,
                        "Provider=${target.provider.name} failed permanently (kind=${e.kind}, failover=$hasMore)"
                    )
                    return e.safeMessage
                }
                RedactingLogger.w(
                    TAG,
                    "Provider=${target.provider.name} failed (kind=${e.kind}); failing over to next configured provider."
                )
            }
        }
        return lastError?.safeMessage ?: NO_PROVIDER_MESSAGE
    }

    fun executeStream(messages: List<LlmMessage>): Flow<String> = flow {
        val candidates = getCandidateTargets()
        if (candidates.isEmpty()) {
            emit(NO_PROVIDER_MESSAGE)
            return@flow
        }
        val systemContext = messages.find { it.role == "system" }?.content ?: ""
        var lastError: LlmCallException? = null

        for ((index, target) in candidates.withIndex()) {
            var emittedAnyChunk = false
            try {
                if (index > 0) {
                    RedactingLogger.w(
                        TAG,
                        "Stream failover attempt #${index + 1}: trying configured provider=${target.provider.name}"
                    )
                }
                executor.stream(target, systemContext, messages).collect { chunk ->
                    if (!emittedAnyChunk && index > 0 && chunk.isNotEmpty()) {
                        RedactingLogger.i(TAG, "Stream failover succeeded on provider=${target.provider.name}")
                    }
                    emittedAnyChunk = true
                    emit(chunk)
                }
                return@flow
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: LlmCallException) {
                lastError = e
                // Never splice two providers' partial responses once output has started streaming.
                val hasMore = index < candidates.lastIndex
                if (emittedAnyChunk || !hasMore || !AiProviderFailoverPlanner.isFailoverEligible(e.kind)) {
                    RedactingLogger.e(
                        TAG,
                        "Stream provider=${target.provider.name} failed (kind=${e.kind}, emitted=$emittedAnyChunk)"
                    )
                    emit(e.safeMessage)
                    return@flow
                }
                RedactingLogger.w(
                    TAG,
                    "Stream provider=${target.provider.name} failed before output (kind=${e.kind}); failing over."
                )
            }
        }
        emit(lastError?.safeMessage ?: NO_PROVIDER_MESSAGE)
    }

    private fun getCandidateTargets(): List<ResolvedProviderTarget> {
        targetProviderOverride?.let { return it() }
        val repo = settingsRepository ?: return emptyList()
        val selected = parseProvider(repo.getLlmProvider())
        val ollamaUrl = repo.getOllamaUrl()
        val customUrl = repo.getLlmCustomUrl()
        val configuredList = getConfiguredProviders()
        val localProviders = configuredList.filter {
            ProviderConfigEvaluator.isLocalOnlyProvider(it, ollamaUrl, customUrl)
        }.toSet()
        val primaryIsLocal = ProviderConfigEvaluator.isLocalOnlyProvider(selected, ollamaUrl, customUrl)

        val orderedProviders = AiProviderFailoverPlanner.buildCandidateChain(
            primary = selected,
            configuredProviders = configuredList,
            failoverEnabled = repo.isAutoProviderFailoverEnabled(),
            primaryIsLocal = primaryIsLocal,
            allowLocalToCloudFailover = repo.isAllowLocalToCloudFailoverEnabled(),
            localProviders = localProviders
        )

        return orderedProviders.mapNotNull { candidate ->
            buildTargetForProvider(repo, selected, candidate, ollamaUrl, customUrl)
        }
    }

    private fun buildTargetForProvider(
        repo: SettingsRepository,
        selectedPrimary: LlmProvider,
        candidate: LlmProvider,
        ollamaUrl: String,
        customUrl: String
    ): ResolvedProviderTarget? {
        val apiKey = resolveApiKey(repo, candidate).orEmpty()
        val model = if (candidate == selectedPrimary) {
            repo.getLlmModel().ifBlank { candidate.defaultModel }
        } else {
            candidate.defaultModel
        }
        if (!ProviderConfigEvaluator.isProviderConfigured(candidate, apiKey, model, ollamaUrl, customUrl)) {
            return null
        }

        val config = when (candidate) {
            LlmProvider.CUSTOM -> LlmConfig(
                url = customUrl,
                headers = parseHeadersJson(repo.getLlmCustomHeaders()),
                responsePath = repo.getLlmCustomResponsePath(),
                requestTemplate = repo.getLlmCustomRequestTemplate(),
                messageFormat = repo.getLlmCustomMessageFormat(),
                systemRole = repo.getLlmCustomSystemRole().takeIf { it.isNotBlank() },
                userRole = repo.getLlmCustomUserRole(),
                assistantRole = repo.getLlmCustomAssistantRole()
            )
            LlmProvider.OLLAMA -> candidate.config.copy(url = ollamaUrl.trim())
            else -> candidate.config
        }
        val isLocal = ProviderConfigEvaluator.isLocalOnlyProvider(candidate, ollamaUrl, customUrl)
        val useCleartextLocal = candidate == LlmProvider.CUSTOM || candidate == LlmProvider.OLLAMA
        return ResolvedProviderTarget(
            provider = candidate,
            apiKey = apiKey,
            model = model,
            config = config,
            isLocalOnly = isLocal,
            useLocalCleartextClient = useCleartextLocal
        )
    }

    private fun resolveApiKey(repo: SettingsRepository, provider: LlmProvider): String? {
        var apiKey = repo.getChatApiKey(provider)
        if (apiKey.isNullOrBlank() && provider == LlmProvider.GROQ) {
            apiKey = BuildConfig.GROQ_API_KEY.takeIf { it.isNotBlank() }
        }
        return apiKey
    }

    private fun parseProvider(name: String): LlmProvider = try {
        LlmProvider.valueOf(name)
    } catch (_: Exception) {
        LlmProvider.GROQ
    }

    private fun parseHeadersJson(jsonStr: String): Map<String, String> {
        return try {
            val element = json.parseToJsonElement(jsonStr)
            if (element is JsonObject) {
                element.mapValues { (_, value) ->
                    if (value is JsonPrimitive) value.content else value.toString()
                }
            } else {
                emptyMap()
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    companion object {
        private const val TAG = "GetAiResponseUseCase"
        const val NO_PROVIDER_MESSAGE =
            "No AI provider is configured yet. Open AI Provider Settings to add an API key or a valid Ollama server URL. Local commands still work."
    }
}
