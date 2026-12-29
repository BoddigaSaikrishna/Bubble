package com.app.assistant.llm

import com.app.assistant.ai.LlmCallException
import com.app.assistant.ai.LlmFailureKind
import com.app.assistant.ai.ProviderConfigEvaluator
import com.app.assistant.common.RedactingLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class FlexibleLlmAdapter(
    private val client: OkHttpClient,
    private val apiKey: String,
    private val model: String,
    private val config: LlmConfig,
    private val provider: LlmProvider
) : LlmAdapter {
    private val json = Json { ignoreUnknownKeys = true }

    private val streamingClient: OkHttpClient by lazy {
        client.newBuilder()
            .readTimeout(STREAM_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .build()
    }

    override suspend fun generateResponse(
        systemContext: String,
        messages: List<LlmMessage>
    ): String? {
        return try {
            generateResponseOrThrow(systemContext, messages)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: LlmCallException) {
            e.safeMessage
        }
    }

    /**
     * Executes a single cancellable HTTP completion request and throws a redacted
     * [LlmCallException] on transport or HTTP failures so upstream failover can react accurately.
     */
    suspend fun generateResponseOrThrow(
        systemContext: String,
        messages: List<LlmMessage>
    ): String? {
        val request = buildRequest(systemContext, messages, isStream = false)
        val rawResponse = suspendCancellableCoroutine<String> { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isCancelled) return
                    cont.resumeWithException(mapTransportException(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { resp ->
                            val bodyText = resp.body?.string().orEmpty()
                            if (!resp.isSuccessful) {
                                val kind = ProviderConfigEvaluator.classifyHttpStatus(resp.code)
                                val detail = RedactingLogger.redact(extractErrorMessage(bodyText) ?: "HTTP ${resp.code}")
                                RedactingLogger.e(
                                    TAG,
                                    "Provider=${provider.name} request failed status=${resp.code} kind=$kind"
                                )
                                val safeMsg = when (resp.code) {
                                    401, 403 -> "${provider.displayName} rejected credentials (HTTP ${resp.code}). Verify your API key."
                                    429 -> "${provider.displayName} rate limit reached (HTTP 429)."
                                    in 500..599 -> "${provider.displayName} server error (HTTP ${resp.code})."
                                    else -> "${provider.displayName} error (HTTP ${resp.code}): $detail"
                                }
                                if (!cont.isCancelled) {
                                    cont.resumeWithException(LlmCallException(kind, resp.code, safeMsg))
                                }
                                return
                            }
                            if (!cont.isCancelled) {
                                cont.resume(bodyText)
                            }
                        }
                    } catch (e: Exception) {
                        if (!cont.isCancelled) {
                            cont.resumeWithException(
                                LlmCallException(LlmFailureKind.UNKNOWN, null, "Failed to read ${provider.displayName} response.", e)
                            )
                        }
                    }
                }
            })
        }

        return extractResponseContent(rawResponse, config.responsePath)
    }

    override fun generateResponseStream(
        systemContext: String,
        messages: List<LlmMessage>
    ): Flow<String> = flow {
        try {
            generateResponseStreamOrThrow(systemContext, messages).collect { emit(it) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: LlmCallException) {
            emit(e.safeMessage)
        }
    }

    /**
     * Streams chunks from the provider while ensuring immediate socket cancellation when the
     * collecting coroutine is cancelled. Throws [LlmCallException] if a failure occurs before
     * or during streaming.
     */
    fun generateResponseStreamOrThrow(
        systemContext: String,
        messages: List<LlmMessage>
    ): Flow<String> = flow {
        val request = buildRequest(systemContext, messages, isStream = true)
        val call = streamingClient.newCall(request)
        val job = currentCoroutineContext()[Job]
        val cancelHandle = job?.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }

        var response: Response? = null
        try {
            val resp = try {
                call.execute()
            } catch (e: IOException) {
                if (!currentCoroutineContext().isActive || call.isCanceled()) {
                    throw CancellationException("LLM streaming cancelled.", e)
                }
                throw mapTransportException(e)
            }
            response = resp

            if (!resp.isSuccessful) {
                val errorBody = resp.body?.string().orEmpty()
                val kind = ProviderConfigEvaluator.classifyHttpStatus(resp.code)
                val detail = RedactingLogger.redact(extractErrorMessage(errorBody) ?: "HTTP ${resp.code}")
                RedactingLogger.e(
                    TAG,
                    "Provider=${provider.name} stream failed status=${resp.code} kind=$kind"
                )
                val safeMsg = when (resp.code) {
                    401, 403 -> "${provider.displayName} rejected credentials (HTTP ${resp.code}). Verify your API key."
                    429 -> "${provider.displayName} rate limit reached (HTTP 429)."
                    in 500..599 -> "${provider.displayName} server error (HTTP ${resp.code})."
                    else -> "${provider.displayName} error (HTTP ${resp.code}): $detail"
                }
                throw LlmCallException(kind, resp.code, safeMsg)
            }

            val responseBody = resp.body
                ?: throw LlmCallException(LlmFailureKind.SERVER_ERROR, resp.code, "Empty response body from ${provider.displayName}.")

            responseBody.byteStream().bufferedReader().use { reader ->
                var line: String?
                while (true) {
                    currentCoroutineContext().ensureActive()
                    line = try {
                        reader.readLine()
                    } catch (e: IOException) {
                        if (!currentCoroutineContext().isActive || call.isCanceled()) {
                            throw CancellationException("LLM stream read cancelled.", e)
                        }
                        throw mapTransportException(e)
                    }
                    val currentLine = line ?: break
                    if (currentLine.startsWith("data: ")) {
                        val dataContent = currentLine.substring(6).trim()
                        if (dataContent == "[DONE]") break
                        if (dataContent.isNotEmpty()) {
                            val chunkText = extractChunkContent(dataContent, config.responsePath)
                            if (!chunkText.isNullOrEmpty()) emit(chunkText)
                        }
                    } else {
                        var cleanedLine = currentLine.trim()
                        if (cleanedLine.endsWith(",")) {
                            cleanedLine = cleanedLine.substring(0, cleanedLine.length - 1).trim()
                        }
                        if (cleanedLine.startsWith("{") && cleanedLine.endsWith("}")) {
                            val chunkText = extractChunkContent(cleanedLine, config.responsePath)
                            if (!chunkText.isNullOrEmpty()) emit(chunkText)
                        }
                    }
                }
            }
        } finally {
            cancelHandle?.dispose()
            try {
                response?.close()
            } catch (_: Exception) {
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun buildRequest(
        systemContext: String,
        messages: List<LlmMessage>,
        isStream: Boolean
    ): Request {
        val completionUrl = if (provider == LlmProvider.CUSTOM) LlmConfig.resolveCompletionUrl(config.url) else config.url
        var url = completionUrl
            .replace("{{API_KEY}}", apiKey)
            .replace("{{MODEL}}", model)

        if (isStream && url.contains(":generateContent")) {
            url = url.replace(":generateContent", ":streamGenerateContent")
            if (!url.contains("alt=sse")) {
                url = if (url.contains("?")) {
                    url.replace("?", "?alt=sse&")
                } else {
                    "$url?alt=sse"
                }
            }
        }

        val requestBuilder = Request.Builder().url(url)
        for ((key, value) in config.headers) {
            val resolvedValue = value
                .replace("{{API_KEY}}", apiKey)
                .replace("{{MODEL}}", model)
            requestBuilder.addHeader(key, resolvedValue)
        }

        val requestBodyString = buildRequestBodyString(systemContext, messages, isStream = isStream)
        val mediaType = config.headers["Content-Type"]?.toMediaTypeOrNull() ?: "application/json".toMediaTypeOrNull()
        return requestBuilder.post(requestBodyString.toRequestBody(mediaType)).build()
    }

    private fun mapTransportException(e: IOException): LlmCallException {
        val rawMsg = e.message.orEmpty()
        return when {
            rawMsg.contains("Insecure HTTP", ignoreCase = true) -> LlmCallException(
                LlmFailureKind.SECURITY_REJECTED,
                null,
                RedactingLogger.redact(rawMsg),
                e
            )
            e is SocketTimeoutException || e is InterruptedIOException -> LlmCallException(
                LlmFailureKind.TIMEOUT,
                null,
                "${provider.displayName} request timed out.",
                e
            )
            e is UnknownHostException -> LlmCallException(
                LlmFailureKind.NETWORK,
                null,
                "Device appears offline or cannot reach ${provider.displayName}.",
                e
            )
            else -> LlmCallException(
                LlmFailureKind.NETWORK,
                null,
                "Unable to connect to ${provider.displayName}.",
                e
            )
        }
    }

    private fun buildRequestBodyString(systemContext: String, messages: List<LlmMessage>, isStream: Boolean): String {
        val hasSystemContextPlaceholder = config.requestTemplate.contains("{{SYSTEM_CONTEXT}}")
        val messagesToSerialize = if (hasSystemContextPlaceholder) {
            messages.filter { it.role != "system" }
        } else {
            messages
        }

        val serializedMessagesBuilder = StringBuilder()
        serializedMessagesBuilder.append("[")
        messagesToSerialize.forEachIndexed { index, msg ->
            val roleValue = when (msg.role) {
                "system" -> config.systemRole ?: "system"
                "user" -> config.userRole
                "assistant" -> config.assistantRole
                else -> msg.role
            }
            val msgJson = if (msg.attachments.isNullOrEmpty()) {
                val escapedContent = escapeJsonString(msg.content)
                config.messageFormat
                    .replace("{{ROLE}}", roleValue)
                    .replace("{{CONTENT}}", escapedContent)
            } else {
                buildMultimodalMessageJson(roleValue, msg.content, msg.attachments, provider)
            }

            serializedMessagesBuilder.append(msgJson)
            if (index < messagesToSerialize.size - 1) {
                serializedMessagesBuilder.append(",")
            }
        }
        serializedMessagesBuilder.append("]")
        val messagesJsonArray = serializedMessagesBuilder.toString()

        var requestBodyString = config.requestTemplate
            .replace("{{MODEL}}", LlmConfig.escapeJsonString(model))
            .replace("{{MESSAGES}}", messagesJsonArray)

        if (hasSystemContextPlaceholder) {
            val resolvedSystemContext = systemContext.ifBlank {
                if (provider == LlmProvider.GEMINI) "You are a helpful AI assistant." else ""
            }
            requestBodyString = requestBodyString.replace("{{SYSTEM_CONTEXT}}", escapeJsonString(resolvedSystemContext))
        }

        if (isStream && provider != LlmProvider.GEMINI) {
            if (requestBodyString.contains("\"stream\": false")) {
                requestBodyString = requestBodyString.replace("\"stream\": false", "\"stream\": true")
            } else if (!requestBodyString.contains("\"stream\"")) {
                requestBodyString = requestBodyString.replaceFirst("{", "{\n  \"stream\": true,\n")
            }
        }
        return requestBodyString
    }

    private fun buildMultimodalMessageJson(
        role: String,
        content: String,
        attachments: List<LlmAttachment>,
        provider: LlmProvider
    ): String {
        return when (provider) {
            LlmProvider.GEMINI -> {
                val parts = mutableListOf<String>()
                parts.add("{\"text\": \"${escapeJsonString(content)}\"}")
                attachments.forEach { att ->
                    parts.add("{\"inlineData\": {\"mimeType\": \"${att.mimeType}\", \"data\": \"${att.base64Data}\"}}")
                }
                "{\"role\": \"$role\", \"parts\": [${parts.joinToString(",")}]}"
            }
            LlmProvider.ANTHROPIC -> {
                val contentArray = mutableListOf<String>()
                contentArray.add("{\"type\": \"text\", \"text\": \"${escapeJsonString(content)}\"}")
                attachments.forEach { att ->
                    if (att.mimeType.startsWith("image/")) {
                        contentArray.add("{\"type\": \"image\", \"source\": {\"type\": \"base64\", \"media_type\": \"${att.mimeType}\", \"data\": \"${att.base64Data}\"}}")
                    } else if (att.mimeType == "application/pdf") {
                        contentArray.add("{\"type\": \"document\", \"source\": {\"type\": \"base64\", \"media_type\": \"${att.mimeType}\", \"data\": \"${att.base64Data}\"}}")
                    }
                }
                "{\"role\": \"$role\", \"content\": [${contentArray.joinToString(",")}]}"
            }
            else -> { // OpenAI, Groq, Ollama, DeepSeek, OpenRouter, Custom
                val contentArray = mutableListOf<String>()
                contentArray.add("{\"type\": \"text\", \"text\": \"${escapeJsonString(content)}\"}")
                attachments.forEach { att ->
                    if (att.mimeType.startsWith("image/")) {
                        contentArray.add("{\"type\": \"image_url\", \"image_url\": {\"url\": \"data:${att.mimeType};base64,${att.base64Data}\"}}")
                    }
                }
                "{\"role\": \"$role\", \"content\": [${contentArray.joinToString(",")}]}"
            }
        }
    }

    private fun extractChunkContent(jsonStr: String, path: String): String? {
        var extracted = extractValueFromJson(jsonStr, path)
        if (!extracted.isNullOrEmpty()) return extracted

        if (path == "choices[0].message.content") {
            extracted = extractValueFromJson(jsonStr, "choices[0].delta.content")
            if (!extracted.isNullOrEmpty()) return extracted
        }

        if (path == "content[0].text") {
            extracted = extractValueFromJson(jsonStr, "delta.text")
            if (!extracted.isNullOrEmpty()) return extracted
        }

        for (fallbackPath in listOf(
            "choices[0].delta.content",
            "delta.text",
            "message.content",
            "candidates[0].content.parts[0].text"
        )) {
            extracted = extractValueFromJson(jsonStr, fallbackPath)
            if (!extracted.isNullOrEmpty()) return extracted
        }
        return null
    }

    private fun extractErrorMessage(errorBody: String): String? {
        return try {
            val element = json.parseToJsonElement(errorBody)
            if (element is kotlinx.serialization.json.JsonObject) {
                val errorObj = element["error"]
                if (errorObj is kotlinx.serialization.json.JsonObject) {
                    val msg = errorObj["message"]
                    if (msg is kotlinx.serialization.json.JsonPrimitive && msg !is kotlinx.serialization.json.JsonNull) return msg.content
                }
                val msg = element["message"] ?: element["error_description"] ?: element["msg"]
                if (msg is kotlinx.serialization.json.JsonPrimitive && msg !is kotlinx.serialization.json.JsonNull) return msg.content
            }
            null
        } catch (_: Exception) {
            RedactingLogger.redact(errorBody.take(120))
        }
    }

    private fun extractResponseContent(rawResponse: String, path: String): String? {
        return try {
            val extracted = extractValueFromJson(rawResponse, path) ?: return null
            extracted.trim()
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Error extracting ${provider.name} response", e)
            null
        }
    }

    private fun extractValueFromJson(jsonStr: String, path: String): String? {
        return try {
            val jsonElement = json.parseToJsonElement(jsonStr)
            val tokens = path.split(Regex("[\\.\\[\\]]+")).filter { it.isNotEmpty() }
            var currentElement = jsonElement
            for (token in tokens) {
                currentElement = when (currentElement) {
                    is kotlinx.serialization.json.JsonObject -> {
                        currentElement[token] ?: return null
                    }
                    is kotlinx.serialization.json.JsonArray -> {
                        val index = token.toIntOrNull() ?: return null
                        if (index in 0 until currentElement.size) {
                            currentElement[index]
                        } else {
                            return null
                        }
                    }
                    else -> return null
                }
            }
            if (currentElement is kotlinx.serialization.json.JsonPrimitive && currentElement !is kotlinx.serialization.json.JsonNull) {
                currentElement.content
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun escapeJsonString(input: String): String = LlmConfig.escapeJsonString(input)

    companion object {
        private const val TAG = "FlexibleLlmAdapter"
        private const val STREAM_READ_TIMEOUT_SECONDS = 45L
    }
}
