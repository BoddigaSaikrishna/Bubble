package com.app.assistant.ai

import com.app.assistant.llm.FlexibleLlmAdapter
import com.app.assistant.llm.LlmMessage
import com.app.assistant.llm.LlmProvider
import com.app.assistant.model.Attachment
import com.app.assistant.usecase.GetAiResponseUseCase
import com.app.assistant.usecase.LlmTargetExecutor
import com.app.assistant.usecase.ProcessChatCommandUseCase
import com.app.assistant.usecase.ResolvedProviderTarget
import com.app.assistant.viewmodel.MainViewModelFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class Phase11AiOrchestrationTest {

    // ----- 1. Ollama & Provider Configuration Detection -----

    @Test
    fun ollamaConfig_falseUntilValidUrlAndModelExplicitlyConfigured() {
        assertFalse(ProviderConfigEvaluator.isOllamaConfigured("", "llama3"))
        assertFalse(ProviderConfigEvaluator.isOllamaConfigured("   ", "llama3"))
        assertFalse(ProviderConfigEvaluator.isOllamaConfigured("not-a-url", "llama3"))
        assertFalse(ProviderConfigEvaluator.isOllamaConfigured("ftp://127.0.0.1:11434", "llama3"))
        assertFalse(ProviderConfigEvaluator.isOllamaConfigured("https://api.example.com/api/chat", "llama3"))
        assertFalse(ProviderConfigEvaluator.isOllamaConfigured("http://10.0.2.2:11434/api/chat", ""))

        assertTrue(ProviderConfigEvaluator.isOllamaConfigured("http://10.0.2.2:11434/api/chat", "llama3"))
        assertTrue(ProviderConfigEvaluator.isOllamaConfigured("http://127.0.0.1:11434/api/chat", "gemma2"))
        assertTrue(ProviderConfigEvaluator.isOllamaConfigured("http://192.168.1.50:11434/api/chat", "mistral"))

        assertFalse(
            ProviderConfigEvaluator.isProviderConfigured(
                provider = LlmProvider.OLLAMA,
                apiKey = "",
                model = "llama3",
                ollamaUrl = ""
            )
        )
        assertTrue(
            ProviderConfigEvaluator.isLocalOnlyProvider(
                provider = LlmProvider.OLLAMA,
                ollamaUrl = "http://127.0.0.1:11434/api/chat"
            )
        )
        assertFalse(
            ProviderConfigEvaluator.isLocalOnlyProvider(
                provider = LlmProvider.OLLAMA,
                ollamaUrl = "https://remote-ollama.myserver.dev/api/chat"
            )
        )
        assertFalse(
            ProviderConfigEvaluator.isProviderConfigured(
                provider = LlmProvider.CUSTOM,
                apiKey = "",
                model = "custom-model",
                customUrl = "https://api.example.com/v1/chat/completions"
            )
        )
        assertFalse(
            ProviderConfigEvaluator.isProviderConfigured(
                provider = LlmProvider.OPENAI,
                apiKey = "",
                model = "gpt-4o"
            )
        )
        assertTrue(
            ProviderConfigEvaluator.isProviderConfigured(
                provider = LlmProvider.GEMINI,
                apiKey = "test-key",
                model = "gemini-2.0-flash"
            )
        )
    }

    // ----- 2. Safe Multi-Provider Failover -----

    @Test
    fun failoverPlanner_usesOnlyConfiguredProvidersAndBlocksUnconfiguredOrLocalToCloud() {
        // Primary unconfigured -> empty (never silently switch to another provider)
        assertTrue(
            AiProviderFailoverPlanner.buildCandidateChain(
                primary = LlmProvider.GEMINI,
                configuredProviders = listOf(LlmProvider.GROQ),
                failoverEnabled = true
            ).isEmpty()
        )

        // Failover disabled -> primary only
        assertEquals(
            listOf(LlmProvider.GROQ),
            AiProviderFailoverPlanner.buildCandidateChain(
                primary = LlmProvider.GROQ,
                configuredProviders = listOf(LlmProvider.GROQ, LlmProvider.OPENAI),
                failoverEnabled = false
            )
        )

        // Cloud failover includes ONLY configured providers
        assertEquals(
            listOf(LlmProvider.GROQ, LlmProvider.GEMINI),
            AiProviderFailoverPlanner.buildCandidateChain(
                primary = LlmProvider.GROQ,
                configuredProviders = listOf(LlmProvider.GROQ, LlmProvider.GEMINI, LlmProvider.GROQ),
                failoverEnabled = true
            )
        )

        // Local Ollama MUST NOT silently fail over to cloud when allowLocalToCloudFailover == false
        assertEquals(
            listOf(LlmProvider.OLLAMA),
            AiProviderFailoverPlanner.buildCandidateChain(
                primary = LlmProvider.OLLAMA,
                configuredProviders = listOf(LlmProvider.OLLAMA, LlmProvider.GROQ, LlmProvider.OPENAI),
                failoverEnabled = true,
                primaryIsLocal = true,
                allowLocalToCloudFailover = false,
                localProviders = setOf(LlmProvider.OLLAMA)
            )
        )

        // Explicit opt-in permits local -> configured cloud failover
        assertEquals(
            listOf(LlmProvider.OLLAMA, LlmProvider.GROQ),
            AiProviderFailoverPlanner.buildCandidateChain(
                primary = LlmProvider.OLLAMA,
                configuredProviders = listOf(LlmProvider.OLLAMA, LlmProvider.GROQ),
                failoverEnabled = true,
                primaryIsLocal = true,
                allowLocalToCloudFailover = true,
                localProviders = setOf(LlmProvider.OLLAMA)
            )
        )
    }

    @Test
    fun getAiResponseUseCase_failsOverOnlyOnEligibleErrorsWithIsolatedCredentials() = runTest {
        val groqTarget = target(LlmProvider.GROQ, apiKey = "groq-secret-1")
        val geminiTarget = target(LlmProvider.GEMINI, apiKey = "gemini-secret-2")
        val called = mutableListOf<Pair<LlmProvider, String>>()

        // 429 RATE_LIMIT triggers failover to configured GEMINI with GEMINI's own key
        val rateLimitUseCase = GetAiResponseUseCase(
            settingsRepository = null,
            client = OkHttpClient(),
            targetProviderOverride = { listOf(groqTarget, geminiTarget) },
            executorOverride = object : LlmTargetExecutor {
                override suspend fun complete(t: ResolvedProviderTarget, systemContext: String, messages: List<LlmMessage>): String? {
                    called.add(t.provider to t.apiKey)
                    if (t.provider == LlmProvider.GROQ) {
                        throw LlmCallException(LlmFailureKind.RATE_LIMIT, 429, "Groq rate limit reached.")
                    }
                    return "Hello from Gemini"
                }
                override fun stream(t: ResolvedProviderTarget, systemContext: String, messages: List<LlmMessage>): Flow<String> = flow {}
            }
        )
        assertEquals("Hello from Gemini", rateLimitUseCase.execute(listOf(LlmMessage("user", "hi"))))
        assertEquals(
            listOf(LlmProvider.GROQ to "groq-secret-1", LlmProvider.GEMINI to "gemini-secret-2"),
            called
        )

        // 401 AUTH_ERROR must NOT fail over silently
        val authCalls = mutableListOf<LlmProvider>()
        val authFailUseCase = GetAiResponseUseCase(
            settingsRepository = null,
            client = OkHttpClient(),
            targetProviderOverride = { listOf(groqTarget, geminiTarget) },
            executorOverride = object : LlmTargetExecutor {
                override suspend fun complete(t: ResolvedProviderTarget, systemContext: String, messages: List<LlmMessage>): String? {
                    authCalls.add(t.provider)
                    throw LlmCallException(LlmFailureKind.AUTH_ERROR, 401, "Invalid API key.")
                }
                override fun stream(t: ResolvedProviderTarget, systemContext: String, messages: List<LlmMessage>): Flow<String> = flow {}
            }
        )
        assertTrue(authFailUseCase.execute(listOf(LlmMessage("user", "hi")))!!.contains("Invalid API key"))
        assertEquals(listOf(LlmProvider.GROQ), authCalls)

        // Empty candidate list returns unconfigured message without executing anything
        val emptyUseCase = GetAiResponseUseCase(
            settingsRepository = null,
            client = OkHttpClient(),
            targetProviderOverride = { emptyList() }
        )
        assertFalse(emptyUseCase.hasConfiguredProvider())
        assertTrue(emptyUseCase.execute(listOf(LlmMessage("user", "hi")))!!.contains("not configured", ignoreCase = true) ||
            emptyUseCase.execute(listOf(LlmMessage("user", "hi")))!!.contains("configured", ignoreCase = true))
    }

    @Test
    fun getAiResponseUseCase_streamFailsOverBeforeOutput_butNeverSplicesAfterPartialOutput() = runTest {
        val groqTarget = target(LlmProvider.GROQ, apiKey = "k1")
        val openaiTarget = target(LlmProvider.OPENAI, apiKey = "k2")

        // Fail BEFORE first chunk -> switches cleanly to OPENAI
        val cleanFailover = GetAiResponseUseCase(
            settingsRepository = null,
            client = OkHttpClient(),
            targetProviderOverride = { listOf(groqTarget, openaiTarget) },
            executorOverride = object : LlmTargetExecutor {
                override suspend fun complete(t: ResolvedProviderTarget, systemContext: String, messages: List<LlmMessage>): String? = null
                override fun stream(t: ResolvedProviderTarget, systemContext: String, messages: List<LlmMessage>): Flow<String> = flow {
                    if (t.provider == LlmProvider.GROQ) {
                        throw LlmCallException(LlmFailureKind.SERVER_ERROR, 503, "Groq unavailable.")
                    }
                    emit("Clean ")
                    emit("answer")
                }
            }
        )
        assertEquals(listOf("Clean ", "answer"), cleanFailover.executeStream(listOf(LlmMessage("user", "hi"))).toList())

        // Fail AFTER first chunk -> MUST NOT call OPENAI or splice partial outputs
        var openaiCalled = false
        val noSplice = GetAiResponseUseCase(
            settingsRepository = null,
            client = OkHttpClient(),
            targetProviderOverride = { listOf(groqTarget, openaiTarget) },
            executorOverride = object : LlmTargetExecutor {
                override suspend fun complete(t: ResolvedProviderTarget, systemContext: String, messages: List<LlmMessage>): String? = null
                override fun stream(t: ResolvedProviderTarget, systemContext: String, messages: List<LlmMessage>): Flow<String> = flow {
                    if (t.provider == LlmProvider.GROQ) {
                        emit("Partial ")
                        throw LlmCallException(LlmFailureKind.NETWORK, null, "Connection dropped.")
                    }
                    openaiCalled = true
                    emit("Wrong splice")
                }
            }
        )
        val splicedChunks = noSplice.executeStream(listOf(LlmMessage("user", "hi"))).toList()
        assertFalse(openaiCalled)
        assertEquals("Partial ", splicedChunks[0])
        assertTrue(splicedChunks[1].contains("Connection dropped"))
    }

    // ----- 3. Timeouts & Cancellation -----

    @Test
    fun httpClientTimeouts_areBoundedForFastFail() {
        val client = MainViewModelFactory.okHttpClient
        assertEquals(15_000, client.connectTimeoutMillis)
        assertEquals(30_000, client.readTimeoutMillis)
        assertEquals(20_000, client.writeTimeoutMillis)
        assertEquals(45_000, client.callTimeoutMillis)
    }

    @Test
    fun flexibleLlmAdapter_timesOutPromptlyAndPropagatesCancellationWithoutFailover() = runBlocking {
        // Real loopback socket that accepts connection and never responds
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val accepted = AtomicBoolean(false)
        val serverThread = Thread {
            try {
                while (!server.isClosed) {
                    val sock = server.accept()
                    accepted.set(true)
                    try {
                        Thread.sleep(5_000)
                    } catch (_: InterruptedException) {
                    } finally {
                        sock.close()
                    }
                }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }

        try {
            val url = "http://127.0.0.1:${server.localPort}/v1/chat/completions"
            val shortTimeoutClient = OkHttpClient.Builder()
                .connectTimeout(1, TimeUnit.SECONDS)
                .readTimeout(350, TimeUnit.MILLISECONDS)
                .callTimeout(700, TimeUnit.MILLISECONDS)
                .build()
            val adapter = FlexibleLlmAdapter(
                client = shortTimeoutClient,
                apiKey = "",
                model = "test-model",
                config = LlmProvider.OPENAI.config.copy(url = url),
                provider = LlmProvider.CUSTOM
            )

            val timeoutErr = try {
                withContext(Dispatchers.IO) {
                    adapter.generateResponseOrThrow("", listOf(LlmMessage("user", "ping")))
                }
                null
            } catch (e: LlmCallException) {
                e
            }
            assertTrue("Expected timeout error, got $timeoutErr", timeoutErr?.kind == LlmFailureKind.TIMEOUT)

            // Cancellation must throw CancellationException promptly and never hang until server exits
            val longTimeoutClient = OkHttpClient.Builder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            val slowAdapter = FlexibleLlmAdapter(
                client = longTimeoutClient,
                apiKey = "",
                model = "test-model",
                config = LlmProvider.OPENAI.config.copy(url = url),
                provider = LlmProvider.CUSTOM
            )
            var sawCancellation = false
            val cancelCompleted = withTimeoutOrNull(2_000L) {
                val job = launch(Dispatchers.IO) {
                    try {
                        slowAdapter.generateResponseOrThrow("", listOf(LlmMessage("user", "ping")))
                    } catch (ce: CancellationException) {
                        sawCancellation = true
                        throw ce
                    }
                }
                delay(150)
                job.cancel()
                job.join()
                true
            }
            assertEquals(true, cancelCompleted)
            assertTrue("Expected CancellationException to propagate", sawCancellation)

            // UseCase must NOT fail over to provider B when cancelled
            var backupCalled = false
            val useCase = GetAiResponseUseCase(
                settingsRepository = null,
                client = OkHttpClient(),
                targetProviderOverride = {
                    listOf(target(LlmProvider.GROQ, "k1"), target(LlmProvider.GEMINI, "k2"))
                },
                executorOverride = object : LlmTargetExecutor {
                    override suspend fun complete(t: ResolvedProviderTarget, systemContext: String, messages: List<LlmMessage>): String? {
                        if (t.provider == LlmProvider.GROQ) throw CancellationException("User cancelled")
                        backupCalled = true
                        return "Should never run"
                    }
                    override fun stream(t: ResolvedProviderTarget, systemContext: String, messages: List<LlmMessage>): Flow<String> = flow {}
                }
            )
            var useCaseCancelled = false
            try {
                useCase.execute(listOf(LlmMessage("user", "hi")))
            } catch (_: CancellationException) {
                useCaseCancelled = true
            }
            assertTrue(useCaseCancelled)
            assertFalse(backupCalled)
        } finally {
            server.close()
            serverThread.interrupt()
        }
    }

    // ----- 4. Per-Attachment External Upload Consent -----

    @Test
    fun attachmentConsent_defaultsToNoUploadAndFiltersStrictlyPerAttachment() {
        val img = Attachment(id = 1L, filePath = "/fake/a.enc", mimeType = "image/jpeg", fileName = "photo.jpg", iv = "iv1")
        val pdf = Attachment(id = 2L, filePath = "/fake/b.enc", mimeType = "application/pdf", fileName = "bill.pdf", iv = "iv2")

        // Default is ALWAYS false (no upload)
        assertFalse(img.approvedForExternalUpload)
        assertFalse(pdf.approvedForExternalUpload)

        // External provider requires consent; local-only provider does not
        assertTrue(ExternalAttachmentConsentPolicy.requiresConsent(listOf(img), isTargetLocalOnly = false))
        assertFalse(ExternalAttachmentConsentPolicy.requiresConsent(listOf(img), isTargetLocalOnly = true))
        assertFalse(ExternalAttachmentConsentPolicy.requiresConsent(emptyList(), isTargetLocalOnly = false))

        // Empty approvedIds -> zero attachments allowed externally
        assertTrue(ExternalAttachmentConsentPolicy.filterApprovedForExternal(listOf(img, pdf), emptySet(), false).isEmpty())
        assertTrue(ProcessChatCommandUseCase.selectConsentedAttachments(listOf(img, pdf), emptySet(), false).isEmpty())

        // Approving ONLY id=1 permits ONLY photo.jpg and blocks bill.pdf
        val subset = ProcessChatCommandUseCase.selectConsentedAttachments(listOf(img, pdf), setOf(1L), false)
        assertEquals(listOf(img), subset)

        // Local-only target permits local attachments without external upload dialog
        assertEquals(listOf(img, pdf), ProcessChatCommandUseCase.selectConsentedAttachments(listOf(img, pdf), emptySet(), true))
    }

    private fun target(provider: LlmProvider, apiKey: String): ResolvedProviderTarget =
        ResolvedProviderTarget(
            provider = provider,
            apiKey = apiKey,
            model = provider.defaultModel,
            config = provider.config,
            isLocalOnly = false,
            useLocalCleartextClient = false
        )
}
