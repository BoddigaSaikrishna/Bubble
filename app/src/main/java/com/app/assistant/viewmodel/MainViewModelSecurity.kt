package com.app.assistant.viewmodel

import androidx.lifecycle.viewModelScope
import com.app.assistant.domain.BiometricPromptState
import com.app.assistant.domain.PendingActionRequest
import com.app.assistant.domain.VoiceAuthDecision
import com.app.assistant.security.ActionAuthorizationEngine
import com.app.assistant.security.AndroidBiometricAuthManager
import com.app.assistant.security.AuthorizationDecision
import com.app.assistant.security.BiometricOutcome
import com.app.assistant.speech.AudioHygieneProcessor
import com.app.assistant.util.Category
import com.app.assistant.voice.WakeWordForegroundService
import com.app.assistant.voice.WakeWordServiceState
import com.app.assistant.voice.WakeWordState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Security gate, live owner voice verification capture, BiometricPrompt fallback handling,
 * and explicit user confirmation workflow extensions for [MainViewModel].
 *
 * Security rule: no sensitive action callback executes unless [ActionAuthorizationEngine]
 * allows it via policy, verified owner voice, or succeeded Android BiometricPrompt — and
 * explicit confirmation succeeds when required by policy.
 */
internal fun MainViewModel.executeWithAuthorization(
    request: PendingActionRequest,
    loadingItemId: Long,
    speak: Boolean,
    category: Category,
    deferConfirmationUntilResolved: Boolean = false,
    onAuthorized: suspend (authSource: String) -> Unit
) {
    // Cancel any stale pending security request cleanly before starting a new one.
    if (_activeAuthChallenge.value != null || _activeConfirmationRequest.value != null) {
        clearPendingSecurityState()
    }

    val decision = securityRuntime.authorizationEngine.evaluate(
        request = request,
        isExplicitlyConfirmed = false
    )

    when (decision) {
        is AuthorizationDecision.Allowed -> {
            viewModelScope.launch {
                onAuthorized(decision.authorizationSource)
            }
        }
        is AuthorizationDecision.NeedsConfirmation -> {
            if (deferConfirmationUntilResolved) {
                // e.g., CALL: resolve contact first (owner already verified or auth off), then confirm with target details.
                viewModelScope.launch {
                    onAuthorized(decision.pendingRequest.authorizationSource ?: ActionAuthorizationEngine.SOURCE_POLICY_ALLOW)
                }
            } else {
                queueConfirmation(
                    request = decision.pendingRequest,
                    loadingItemId = loadingItemId,
                    speak = speak,
                    category = category
                ) {
                    onAuthorized(decision.pendingRequest.authorizationSource ?: ActionAuthorizationEngine.SOURCE_POLICY_ALLOW)
                }
            }
        }
        is AuthorizationDecision.NeedsOwnerVerification -> {
            pendingActionLoadingId = loadingItemId
            pendingActionSpeak = speak
            pendingActionCategory = category
            pendingAfterAuth = { authSource ->
                val postAuthDecision = securityRuntime.authorizationEngine.evaluate(
                    request = decision.pendingRequest.copy(
                        isAuthorized = true,
                        authorizationSource = authSource
                    ),
                    isExplicitlyConfirmed = false
                )
                when (postAuthDecision) {
                    is AuthorizationDecision.Allowed -> onAuthorized(authSource)
                    is AuthorizationDecision.NeedsConfirmation -> {
                        if (deferConfirmationUntilResolved) {
                            onAuthorized(authSource)
                        } else {
                            queueConfirmation(
                                request = postAuthDecision.pendingRequest,
                                loadingItemId = loadingItemId,
                                speak = speak,
                                category = category
                            ) {
                                onAuthorized(authSource)
                            }
                        }
                    }
                    is AuthorizationDecision.Denied -> {
                        processResponse(postAuthDecision.reason, loadingItemId, speak, Category.OTHER)
                    }
                    is AuthorizationDecision.NeedsOwnerVerification -> {
                        processResponse(postAuthDecision.reason, loadingItemId, speak, Category.OTHER)
                    }
                }
            }
            _biometricPromptState.value = BiometricPromptState.Idle
            _activeAuthChallenge.value = com.app.assistant.presentation.components.PendingAuthChallenge(
                request = decision.pendingRequest,
                reason = decision.reason,
                canRunVoiceAuth = decision.canRunVoiceAuth,
                allowBiometricFallback = decision.allowBiometricFallback,
                isLockedOut = decision.isLockedOut,
                lockoutRemainingSeconds = decision.lockoutRemainingSeconds,
                challengePhrase = if (decision.canRunVoiceAuth && !decision.isLockedOut) {
                    com.app.assistant.security.ChallengePhraseGenerator.nextDistinctPhrase(null)
                } else {
                    null
                }
            )
            // Keep screen calm while waiting for verification; stop TTS if speaking.
            if (isSpeaking.value) {
                stopTextToSpeech()
            }
            if (decision.isLockedOut) {
                startChallengeLockoutTicker()
            }
        }
        is AuthorizationDecision.Denied -> {
            processResponse(decision.reason, loadingItemId, speak, Category.OTHER)
        }
    }
}

internal fun MainViewModel.requestExplicitConfirmation(
    request: PendingActionRequest,
    loadingItemId: Long,
    speak: Boolean,
    category: Category,
    onConfirmed: suspend () -> Unit
) {
    queueConfirmation(request, loadingItemId, speak, category, onConfirmed)
}

private fun MainViewModel.queueConfirmation(
    request: PendingActionRequest,
    loadingItemId: Long,
    speak: Boolean,
    category: Category,
    onConfirmed: suspend () -> Unit
) {
    pendingActionLoadingId = loadingItemId
    pendingActionSpeak = speak
    pendingActionCategory = category
    pendingAfterConfirm = onConfirmed
    _activeAuthChallenge.value = null
    _activeConfirmationRequest.value = request
}

fun MainViewModel.confirmPendingAction() {
    val request = _activeConfirmationRequest.value ?: return
    val action = pendingAfterConfirm
    clearPendingSecurityState()
    if (action != null) {
        viewModelScope.launch {
            action()
        }
    } else {
        triggerToast("No pending action available for ${request.title}.")
    }
}

fun MainViewModel.cancelPendingSecurityAction() {
    stopSecurityVoiceCapture()
    val loadingId = pendingActionLoadingId
    val speak = pendingActionSpeak
    val title = _activeConfirmationRequest.value?.title ?: _activeAuthChallenge.value?.request?.title ?: "Action"
    clearPendingSecurityState()
    if (loadingId != null) {
        processResponse("$title cancelled before execution.", loadingId, speak, Category.OTHER)
    }
}

fun MainViewModel.requestBiometricForPendingAction() {
    val challenge = _activeAuthChallenge.value ?: return
    if (!challenge.allowBiometricFallback) {
        _biometricPromptState.value = BiometricPromptState.Unavailable(
            "Biometric fallback is disabled in Security Settings."
        )
        return
    }
    stopSecurityVoiceCapture()
    _biometricPromptState.value = BiometricPromptState.Prompting(
        pendingActionTitle = challenge.request.title,
        pendingActionSummary = challenge.request.description,
        reason = challenge.reason
    )
    val policy = settingsRepository.getSecurityPolicy()
    viewModelScope.launch {
        _uiEvent.send(
            UIEvent.RequestBiometricAuth(
                title = "Authorize ${challenge.request.title}",
                subtitle = "BUBBLY Owner Security Gate",
                description = "${challenge.request.description}\n${AndroidBiometricAuthManager.HONEST_DISCLOSURE}",
                requireStrongOnly = policy.requireStrongBiometricOnly,
                allowDeviceCredential = policy.allowDeviceCredentialFallback
            )
        )
    }
}

fun MainViewModel.onBiometricOutcome(outcome: BiometricOutcome) {
    val challenge = _activeAuthChallenge.value
    if (challenge == null) {
        _biometricPromptState.value = BiometricPromptState.Idle
        return
    }

    when (outcome) {
        is BiometricOutcome.Success -> {
            _biometricPromptState.value = BiometricPromptState.Succeeded
            // Mint a single-use grant bound strictly to this exact pending action request.
            securityRuntime.authorizationEngine.grantForAction(
                challenge.request,
                ActionAuthorizationEngine.SOURCE_BIOMETRIC_DEVICE
            )
            val callback = pendingAfterAuth
            pendingAfterAuth = null
            _activeAuthChallenge.value = null
            if (callback != null) {
                viewModelScope.launch {
                    callback(ActionAuthorizationEngine.SOURCE_BIOMETRIC_DEVICE)
                }
            }
            _biometricPromptState.value = BiometricPromptState.Idle
        }
        is BiometricOutcome.Failed,
        is BiometricOutcome.Cancelled,
        is BiometricOutcome.Unavailable -> {
            _biometricPromptState.value = AndroidBiometricAuthManager.mapOutcomeToState(outcome)
        }
    }
}

fun MainViewModel.refreshPendingChallengePhrase() {
    _activeAuthChallenge.update { cur ->
        if (cur == null || !cur.canRunVoiceAuth || cur.isLockedOut) {
            cur
        } else {
            cur.copy(
                challengePhrase = com.app.assistant.security.ChallengePhraseGenerator.nextDistinctPhrase(
                    cur.challengePhrase
                )
            )
        }
    }
}

fun MainViewModel.startPendingVoiceVerification() {
    val challenge = _activeAuthChallenge.value ?: return
    if (!challenge.canRunVoiceAuth || challenge.isCapturingVoice) return
    val lockoutSec = securityRuntime.voiceAuthManager.getRemainingLockoutSeconds()
    if (lockoutSec > 0L) {
        _activeAuthChallenge.update {
            it?.copy(isLockedOut = true, lockoutRemainingSeconds = lockoutSec, canRunVoiceAuth = false)
        }
        startChallengeLockoutTicker()
        return
    }

    stopSecurityVoiceCapture()
    securityCaptureChunks.clear()
    _biometricPromptState.value = BiometricPromptState.Idle

    val wwState = WakeWordServiceState.state.value
    if (wwState == WakeWordState.LISTENING ||
        wwState == WakeWordState.STARTING ||
        wwState == WakeWordState.TRIGGERED
    ) {
        pausedWakeWordForSecurityCapture = true
        WakeWordForegroundService.sendAction(getApplication(), WakeWordForegroundService.ACTION_PAUSE)
    } else {
        pausedWakeWordForSecurityCapture = false
    }

    val processor = AudioHygieneProcessor(
        context = getApplication(),
        scope = viewModelScope,
        isHandsFree = true,
        useVoiceCommunicationRouting = false,
        onError = { msg ->
            viewModelScope.launch(Dispatchers.Main) {
                stopSecurityVoiceCapture()
                _activeAuthChallenge.update {
                    it?.copy(
                        isCapturingVoice = false,
                        voiceCaptureAmplitude = 0f,
                        lastVoiceDecision = VoiceAuthDecision.NotConfigured(
                            reason = msg,
                            modelInstalled = securityRuntime.speakerModelManager.isModelDownloaded(),
                            profileEnrolled = securityRuntime.profileStore.hasProfile()
                        )
                    )
                }
            }
        },
        onSamplesReady = { chunk ->
            securityCaptureChunks.add(chunk.copyOf())
            val now = System.currentTimeMillis()
            if (now - lastSecurityAmpDispatchMs >= 60L) {
                lastSecurityAmpDispatchMs = now
                var sumSq = 0.0
                for (s in chunk) sumSq += s * s
                val rms = kotlin.math.sqrt(sumSq / chunk.size.coerceAtLeast(1)).toFloat()
                val amp = (rms / 0.16f).coerceIn(0f, 1f)
                _activeAuthChallenge.update { it?.copy(voiceCaptureAmplitude = amp) }
            }
        }
    )
    securityAudioProcessor = processor
    if (processor.start()) {
        _activeAuthChallenge.update {
            it?.copy(isCapturingVoice = true, voiceCaptureAmplitude = 0f, lastVoiceDecision = null)
        }
        securityAutoStopJob = viewModelScope.launch {
            delay(4500L)
            stopPendingVoiceVerificationAndEvaluate()
        }
    } else {
        securityAudioProcessor = null
        resumeWakeWordAfterSecurityCaptureIfNeeded()
        triggerToast("Microphone unavailable for voice verification.")
    }
}

fun MainViewModel.stopPendingVoiceVerificationAndEvaluate() {
    val challenge = _activeAuthChallenge.value ?: return
    if (!challenge.isCapturingVoice) return
    val samples = finishSecurityVoiceCaptureAndFlatten()
    _activeAuthChallenge.update { it?.copy(isCapturingVoice = false, voiceCaptureAmplitude = 0f) }

    viewModelScope.launch(Dispatchers.IO) {
        try {
            val decision = securityRuntime.voiceAuthManager.verifyOwnerVoice(samples, 16000)
            when (decision) {
                is VoiceAuthDecision.VerifiedOwner -> {
                    // Mint a single-use grant bound strictly to this exact pending action request.
                    securityRuntime.authorizationEngine.grantForAction(
                        challenge.request,
                        ActionAuthorizationEngine.SOURCE_VOICE_OWNER
                    )
                    val callback = pendingAfterAuth
                    pendingAfterAuth = null
                    _activeAuthChallenge.value = null
                    if (callback != null) {
                        withContext(Dispatchers.Main) {
                            callback(ActionAuthorizationEngine.SOURCE_VOICE_OWNER)
                        }
                    }
                }
                is VoiceAuthDecision.LockedOut -> {
                    securityRuntime.authorizationEngine.revokeAllGrants("Voice auth locked out.")
                    _activeAuthChallenge.update {
                        it?.copy(
                            lastVoiceDecision = decision,
                            isLockedOut = true,
                            canRunVoiceAuth = false,
                            lockoutRemainingSeconds = decision.cooldownRemainingSeconds
                        )
                    }
                    startChallengeLockoutTicker()
                }
                else -> {
                    _activeAuthChallenge.update {
                        it?.copy(
                            lastVoiceDecision = decision,
                            canRunVoiceAuth = decision !is VoiceAuthDecision.NotConfigured
                        )
                    }
                }
            }
        } finally {
            samples.fill(0f)
        }
    }
}

private fun MainViewModel.finishSecurityVoiceCaptureAndFlatten(): FloatArray {
    securityAutoStopJob?.cancel()
    securityAutoStopJob = null
    securityAudioProcessor?.stop()
    securityAudioProcessor = null
    resumeWakeWordAfterSecurityCaptureIfNeeded()

    val snapshot: List<FloatArray>
    synchronized(securityCaptureChunks) {
        snapshot = securityCaptureChunks.toList()
        securityCaptureChunks.clear()
    }
    val total = snapshot.sumOf { it.size }
    val out = FloatArray(total)
    var offset = 0
    for (chunk in snapshot) {
        System.arraycopy(chunk, 0, out, offset, chunk.size)
        offset += chunk.size
        chunk.fill(0f)
    }
    return out
}

internal fun MainViewModel.stopSecurityVoiceCapture() {
    securityAutoStopJob?.cancel()
    securityAutoStopJob = null
    securityAudioProcessor?.stop()
    securityAudioProcessor = null
    synchronized(securityCaptureChunks) {
        securityCaptureChunks.forEach { it.fill(0f) }
        securityCaptureChunks.clear()
    }
    resumeWakeWordAfterSecurityCaptureIfNeeded()
}

private fun MainViewModel.resumeWakeWordAfterSecurityCaptureIfNeeded() {
    if (!pausedWakeWordForSecurityCapture) return
    pausedWakeWordForSecurityCapture = false
    if (settingsRepository.isWakeWordEnabled()) {
        WakeWordForegroundService.sendAction(getApplication(), WakeWordForegroundService.ACTION_RESUME)
    }
}

private fun MainViewModel.startChallengeLockoutTicker() {
    securityLockoutTickerJob?.cancel()
    securityLockoutTickerJob = viewModelScope.launch {
        while (true) {
            val remaining = securityRuntime.voiceAuthManager.getRemainingLockoutSeconds()
            val cur = _activeAuthChallenge.value ?: break
            if (remaining <= 0L) {
                val ready = securityRuntime.speakerModelManager.isModelDownloaded() &&
                    securityRuntime.profileStore.hasProfile() &&
                    settingsRepository.isVoiceProfileEnrolled()
                _activeAuthChallenge.value = cur.copy(
                    isLockedOut = false,
                    lockoutRemainingSeconds = 0L,
                    canRunVoiceAuth = ready
                )
                break
            } else {
                _activeAuthChallenge.value = cur.copy(
                    isLockedOut = true,
                    lockoutRemainingSeconds = remaining,
                    canRunVoiceAuth = false
                )
            }
            delay(1000L)
        }
    }
}

internal fun MainViewModel.clearPendingSecurityState() {
    securityLockoutTickerJob?.cancel()
    securityLockoutTickerJob = null
    pendingAfterAuth = null
    pendingAfterConfirm = null
    pendingActionLoadingId = null
    pendingActionSpeak = false
    pendingActionCategory = Category.OTHER
    _activeAuthChallenge.value = null
    _activeConfirmationRequest.value = null
    _biometricPromptState.value = BiometricPromptState.Idle
}

internal fun newSecurityRequestId(): String = UUID.randomUUID().toString()
