package com.app.assistant.ai

import com.app.assistant.llm.LlmProvider
import com.app.assistant.model.Attachment
import java.io.IOException
import java.net.URI

/**
 * Classifies LLM transport and API errors so failover and retry decisions never
 * silently mask security rejections, credential errors, or coroutine cancellation.
 */
enum class LlmFailureKind {
    TIMEOUT,
    NETWORK,
    RATE_LIMIT,
    SERVER_ERROR,
    AUTH_ERROR,
    CLIENT_ERROR,
    SECURITY_REJECTED,
    CANCELLED,
    UNKNOWN
}

/**
 * Structured, privacy-safe exception thrown by internal LLM adapter calls.
 * [safeMessage] never contains API keys, query parameters, prompt text, or attachment bytes.
 */
class LlmCallException(
    val kind: LlmFailureKind,
    val httpStatus: Int? = null,
    val safeMessage: String,
    cause: Throwable? = null
) : IOException(safeMessage, cause)

/**
 * Pure-Kotlin configuration validator for all [LlmProvider] backends.
 *
 * Key invariant: [LlmProvider.OLLAMA] is NOT assumed configured on a fresh install;
 * it requires an explicit, valid non-placeholder HTTP/HTTPS server URL and non-blank model.
 */
object ProviderConfigEvaluator {

    private val PLACEHOLDER_HOSTS = setOf(
        "api.example.com",
        "example.com",
        "www.example.com"
    )

    private val LOOPBACK_HOSTS = setOf(
        "localhost",
        "127.0.0.1",
        "::1",
        "10.0.2.2",
        "10.0.3.2"
    )

    fun extractHost(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return null
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            uri.host?.lowercase()?.removePrefix("[")?.removeSuffix("]")?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    fun isValidHttpUrl(rawUrl: String): Boolean {
        val host = extractHost(rawUrl) ?: return false
        return host !in PLACEHOLDER_HOSTS
    }

    fun isLocalEndpointUrl(rawUrl: String): Boolean {
        val host = extractHost(rawUrl) ?: return false
        if (host in LOOPBACK_HOSTS) return true
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
            val a = parts[0].toInt()
            val b = parts[1].toInt()
            if (a == 10) return true
            if (a == 192 && b == 168) return true
            if (a == 172 && b in 16..31) return true
        }
        return false
    }

    fun isOllamaConfigured(ollamaUrl: String, model: String): Boolean {
        return isValidHttpUrl(ollamaUrl) && model.isNotBlank()
    }

    fun isProviderConfigured(
        provider: LlmProvider,
        apiKey: String?,
        model: String,
        ollamaUrl: String = "",
        customUrl: String = ""
    ): Boolean {
        if (model.isBlank()) return false
        return when (provider) {
            LlmProvider.OLLAMA -> isOllamaConfigured(ollamaUrl, model)
            LlmProvider.CUSTOM -> isValidHttpUrl(customUrl)
            LlmProvider.GROQ,
            LlmProvider.OPENAI,
            LlmProvider.OPEN_ROUTER,
            LlmProvider.DEEPSEEK,
            LlmProvider.GEMINI,
            LlmProvider.ANTHROPIC -> !apiKey.isNullOrBlank()
        }
    }

    fun isLocalOnlyProvider(
        provider: LlmProvider,
        ollamaUrl: String = "",
        customUrl: String = ""
    ): Boolean = when (provider) {
        LlmProvider.OLLAMA -> isLocalEndpointUrl(ollamaUrl)
        LlmProvider.CUSTOM -> isLocalEndpointUrl(customUrl)
        else -> false
    }

    fun classifyHttpStatus(code: Int): LlmFailureKind = when {
        code == 401 || code == 403 -> LlmFailureKind.AUTH_ERROR
        code == 429 -> LlmFailureKind.RATE_LIMIT
        code in 500..599 -> LlmFailureKind.SERVER_ERROR
        code in 400..499 -> LlmFailureKind.CLIENT_ERROR
        else -> LlmFailureKind.UNKNOWN
    }
}

/**
 * Deterministic multi-provider failover planner.
 *
 * Security invariants:
 * - Only providers explicitly present in [configuredProviders] are ever returned.
 * - When [failoverEnabled] is false, never falls back away from [primary].
 * - When [primaryIsLocal] is true and [allowLocalToCloudFailover] is false, never silently
 *   routes local Ollama/LAN prompts to a cloud provider.
 */
object AiProviderFailoverPlanner {

    fun isFailoverEligible(kind: LlmFailureKind): Boolean = when (kind) {
        LlmFailureKind.TIMEOUT,
        LlmFailureKind.NETWORK,
        LlmFailureKind.RATE_LIMIT,
        LlmFailureKind.SERVER_ERROR -> true
        LlmFailureKind.AUTH_ERROR,
        LlmFailureKind.CLIENT_ERROR,
        LlmFailureKind.SECURITY_REJECTED,
        LlmFailureKind.CANCELLED,
        LlmFailureKind.UNKNOWN -> false
    }

    fun buildCandidateChain(
        primary: LlmProvider,
        configuredProviders: List<LlmProvider>,
        failoverEnabled: Boolean,
        primaryIsLocal: Boolean = false,
        allowLocalToCloudFailover: Boolean = false,
        localProviders: Set<LlmProvider> = emptySet()
    ): List<LlmProvider> {
        val uniqueConfigured = configuredProviders.distinct()
        if (uniqueConfigured.isEmpty()) return emptyList()

        // Never silently redirect requests away from an unconfigured primary provider.
        if (primary !in uniqueConfigured) return emptyList()
        if (!failoverEnabled) return listOf(primary)

        val ordered = mutableListOf(primary)
        for (candidate in uniqueConfigured) {
            if (candidate == primary) continue
            if (primaryIsLocal && !allowLocalToCloudFailover && candidate !in localProviders) {
                continue
            }
            ordered.add(candidate)
        }
        return ordered
    }
}

/**
 * Pending explicit user consent request before decrypting and uploading images or files
 * to an external AI provider. Defaults to NO upload (`approvedIds` starts empty).
 */
data class PendingAttachmentConsent(
    val questionText: String,
    val attachments: List<Attachment>,
    val targetProviderName: String,
    val isVoiceSpeak: Boolean
)

/**
 * Enforces explicit per-attachment upload consent (default deny) for external AI providers.
 */
object ExternalAttachmentConsentPolicy {

    fun requiresConsent(
        attachments: List<Attachment>,
        isTargetLocalOnly: Boolean
    ): Boolean = attachments.isNotEmpty() && !isTargetLocalOnly

    fun filterApprovedForExternal(
        attachments: List<Attachment>,
        approvedIds: Set<Long>,
        isTargetLocalOnly: Boolean
    ): List<Attachment> {
        if (isTargetLocalOnly) return attachments
        if (approvedIds.isEmpty()) return emptyList()
        return attachments.filter { it.id in approvedIds }
    }
}
