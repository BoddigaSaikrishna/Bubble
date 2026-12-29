package com.app.assistant.voice

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shared reactive state bridge between [WakeWordForegroundService] and the UI/Activity layer.
 */
object WakeWordServiceState {
    private val _state = MutableStateFlow(WakeWordState.STOPPED)
    val state: StateFlow<WakeWordState> = _state.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _isPausedForCommand = MutableStateFlow(false)
    val isPausedForCommand: StateFlow<Boolean> = _isPausedForCommand.asStateFlow()

    private val _detectionEvents = MutableSharedFlow<WakeWordDetectionEvent>(extraBufferCapacity = 4)
    val detectionEvents: SharedFlow<WakeWordDetectionEvent> = _detectionEvents.asSharedFlow()

    @Volatile
    var isAppInForeground: Boolean = false

    var onStopRequestedFromNotification: (() -> Unit)? = null
    var onMuteToggleRequestedFromNotification: (() -> Unit)? = null

    fun updateState(newState: WakeWordState, errorMessage: String? = null) {
        _state.value = newState
        _lastError.value = errorMessage
    }

    fun setMuted(muted: Boolean) {
        _isMuted.value = muted
    }

    fun setPausedForCommand(paused: Boolean) {
        _isPausedForCommand.value = paused
    }

    fun emitDetection(event: WakeWordDetectionEvent) {
        _detectionEvents.tryEmit(event)
    }

    fun reset() {
        _state.value = WakeWordState.STOPPED
        _lastError.value = null
        _isPausedForCommand.value = false
    }
}
