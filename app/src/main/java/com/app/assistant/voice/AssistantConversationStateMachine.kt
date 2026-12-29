package com.app.assistant.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Single authoritative assistant conversation state covering wake activation,
 * command listening, command processing, spoken responses, and bounded error recovery.
 */
enum class AssistantConversationState(val label: String) {
    IDLE("Idle"),
    WAKE_PHRASE_DETECTED("Wake Word Detected"),
    LISTENING_FOR_COMMAND("Listening for Command"),
    PROCESSING_COMMAND("Thinking"),
    SPEAKING_RESPONSE("Speaking"),
    ERROR_RECOVERY("Recovering Mic")
}

sealed class RecoveryAction {
    object None : RecoveryAction()
    data class RetryCommandListening(val attempt: Int, val delayMs: Long) : RecoveryAction()
    object ReturnToIdle : RecoveryAction()
}

/**
 * Thread-safe, session-scoped conversation state machine preventing duplicate ASR callbacks,
 * simultaneous microphone sessions, and unbounded restart loops.
 */
class AssistantConversationStateMachine(
    private val maxWakeRetries: Int = DEFAULT_MAX_WAKE_RETRIES
) {
    private val _state = MutableStateFlow(AssistantConversationState.IDLE)
    val state: StateFlow<AssistantConversationState> = _state.asStateFlow()

    private var activeSessionId: Long = 0L
    private var completedSessionId: Long = -1L
    private var wakeTriggeredSession: Boolean = false
    private var wakeRetryCount: Int = 0

    @Synchronized
    fun currentSessionId(): Long = activeSessionId

    @Synchronized
    fun isWakeTriggeredSession(): Boolean = wakeTriggeredSession

    @Synchronized
    fun beginListeningSession(fromWakePhrase: Boolean = false): Long {
        activeSessionId += 1L
        wakeTriggeredSession = fromWakePhrase
        if (!fromWakePhrase) {
            wakeRetryCount = 0
        }
        _state.value = AssistantConversationState.LISTENING_FOR_COMMAND
        return activeSessionId
    }

    /**
     * Marks a session as having received a bare wake phrase. Returns false if the callback
     * is stale or duplicated for an already-completed session.
     */
    @Synchronized
    fun onWakePhraseDetected(sessionId: Long = activeSessionId): Boolean {
        if (sessionId != activeSessionId || sessionId == completedSessionId) return false
        completedSessionId = sessionId
        wakeTriggeredSession = true
        wakeRetryCount = 0
        _state.value = AssistantConversationState.WAKE_PHRASE_DETECTED
        return true
    }

    /**
     * Marks a session as accepted for command/question processing.
     * Returns false for stale/duplicate callbacks.
     */
    @Synchronized
    fun onCommandAccepted(sessionId: Long = activeSessionId): Boolean {
        if (sessionId != activeSessionId || sessionId == completedSessionId) return false
        completedSessionId = sessionId
        wakeRetryCount = 0
        wakeTriggeredSession = false
        _state.value = AssistantConversationState.PROCESSING_COMMAND
        return true
    }

    @Synchronized
    fun onEmptyResult(sessionId: Long = activeSessionId): RecoveryAction {
        if (sessionId != activeSessionId || sessionId == completedSessionId) return RecoveryAction.None
        completedSessionId = sessionId
        return handleRecoverableSilenceOrError(isTimeoutOrNoMatch = true)
    }

    @Synchronized
    fun onRecognitionError(
        sessionId: Long = activeSessionId,
        isRetriable: Boolean
    ): RecoveryAction {
        if (sessionId != activeSessionId || sessionId == completedSessionId) return RecoveryAction.None
        completedSessionId = sessionId
        if (!isRetriable) {
            wakeRetryCount = 0
            wakeTriggeredSession = false
            _state.value = AssistantConversationState.IDLE
            return RecoveryAction.ReturnToIdle
        }
        return handleRecoverableSilenceOrError(isTimeoutOrNoMatch = true)
    }

    @Synchronized
    fun onProcessingComplete(willSpeak: Boolean) {
        if (willSpeak) {
            _state.value = AssistantConversationState.SPEAKING_RESPONSE
        } else if (_state.value == AssistantConversationState.PROCESSING_COMMAND) {
            _state.value = AssistantConversationState.IDLE
        }
    }

    @Synchronized
    fun onTtsStarted() {
        _state.value = AssistantConversationState.SPEAKING_RESPONSE
    }

    @Synchronized
    fun onTtsFinished(isHandsFreeActive: Boolean) {
        if (_state.value == AssistantConversationState.SPEAKING_RESPONSE) {
            _state.value = if (isHandsFreeActive) {
                AssistantConversationState.LISTENING_FOR_COMMAND
            } else {
                AssistantConversationState.IDLE
            }
        }
    }

    @Synchronized
    fun onInterruptedOrCancelled() {
        // Invalidate current session so any late/trailing ASR callbacks are dropped.
        completedSessionId = activeSessionId
        wakeRetryCount = 0
        wakeTriggeredSession = false
        _state.value = AssistantConversationState.IDLE
    }

    @Synchronized
    fun onAppBackgrounded(keepListeningForScreenMode: Boolean) {
        if (!keepListeningForScreenMode) {
            onInterruptedOrCancelled()
        }
    }

    @Synchronized
    fun onPermissionDenied() = onInterruptedOrCancelled()

    @Synchronized
    fun onAudioFocusLost() = onInterruptedOrCancelled()

    private fun handleRecoverableSilenceOrError(isTimeoutOrNoMatch: Boolean): RecoveryAction {
        if (wakeTriggeredSession && isTimeoutOrNoMatch && wakeRetryCount < maxWakeRetries) {
            wakeRetryCount += 1
            _state.value = AssistantConversationState.ERROR_RECOVERY
            return RecoveryAction.RetryCommandListening(attempt = wakeRetryCount, delayMs = RETRY_DELAY_MS)
        }
        wakeRetryCount = 0
        wakeTriggeredSession = false
        _state.value = AssistantConversationState.IDLE
        return RecoveryAction.ReturnToIdle
    }

    companion object {
        const val DEFAULT_MAX_WAKE_RETRIES = 1
        const val RETRY_DELAY_MS = 350L
    }
}
