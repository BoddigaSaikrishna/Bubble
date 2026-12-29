package com.app.assistant.domain

/**
 * Audio quality metrics computed locally before speaker verification or enrollment.
 */
data class AudioQualityReport(
    val isAcceptable: Boolean,
    val durationMs: Long,
    val rmsEnergy: Float,
    val peakAmplitude: Float,
    val estimatedSnrDb: Float,
    val clippingRatio: Float,
    val rejectionReason: String? = null
)

/**
 * Result of anti-replay and anti-spoofing heuristics on a fresh audio capture.
 */
data class SpoofCheckReport(
    val passed: Boolean,
    val livenessScore: Float,
    val zeroCrossingVariance: Float,
    val spectralFlatness: Float,
    val isDuplicateReplay: Boolean = false,
    val reason: String? = null
)

/**
 * Final outcome of owner voice authentication before any sensitive action is allowed.
 */
sealed class VoiceAuthDecision {
    data class VerifiedOwner(
        val similarityScore: Float,
        val thresholdUsed: Float,
        val qualityReport: AudioQualityReport,
        val spoofReport: SpoofCheckReport
    ) : VoiceAuthDecision()

    data class RejectedSpeaker(
        val similarityScore: Float,
        val thresholdUsed: Float,
        val failedAttemptsInWindow: Int,
        val remainingAttemptsBeforeLockout: Int,
        val reason: String
    ) : VoiceAuthDecision()

    data class RejectedLowQuality(
        val qualityReport: AudioQualityReport
    ) : VoiceAuthDecision()

    data class RejectedSpoofOrReplay(
        val spoofReport: SpoofCheckReport
    ) : VoiceAuthDecision()

    data class LockedOut(
        val cooldownRemainingSeconds: Long,
        val failedAttempts: Int
    ) : VoiceAuthDecision()

    data class NotConfigured(
        val reason: String,
        val modelInstalled: Boolean,
        val profileEnrolled: Boolean
    ) : VoiceAuthDecision()
}

/**
 * State of the Android BiometricPrompt fallback flow.
 */
sealed class BiometricPromptState {
    object Idle : BiometricPromptState()
    data class Prompting(
        val pendingActionTitle: String,
        val pendingActionSummary: String,
        val reason: String
    ) : BiometricPromptState()
    object Succeeded : BiometricPromptState()
    data class Failed(val message: String, val isLockout: Boolean = false) : BiometricPromptState()
    object Cancelled : BiometricPromptState()
    data class Unavailable(val reason: String) : BiometricPromptState()
}

/**
 * Pending consequential or sensitive command awaiting voice/biometric auth or explicit user confirmation.
 */
data class PendingActionRequest(
    val id: String,
    val actionType: SupportedActionType,
    val title: String,
    val description: String,
    val targetLabel: String,
    val secondaryPayload: String? = null,
    val requiresBiometricOrVoiceAuth: Boolean = true,
    val requiresExplicitConfirmation: Boolean = true,
    val isAuthorized: Boolean = false,
    val authorizationSource: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
)

/**
 * Configurable owner security policy settings.
 */
data class SecurityPolicyConfig(
    val voiceAuthEnabled: Boolean = true,
    val similarityThreshold: Float = 0.65f,
    val antiSpoofEnabled: Boolean = true,
    val antiSpoofSensitivity: Float = 0.55f,
    val requireNeuralPad: Boolean = false,
    val maxFailedAttempts: Int = 3,
    val lockoutCooldownSeconds: Int = 60,
    val biometricFallbackEnabled: Boolean = true,
    val allowDeviceCredentialFallback: Boolean = true,
    val requireStrongBiometricOnly: Boolean = false,
    val requireConfirmationForCalls: Boolean = true,
    val requireConfirmationForSms: Boolean = true,
    val requireConfirmationForAppLaunch: Boolean = false,
    val requireAuthForNavigationAndAlarms: Boolean = true
)

/**
 * Redacted security event recorded locally for owner transparency.
 */
data class SecurityAuditEntry(
    val id: Long,
    val timestampMillis: Long,
    val eventType: String,
    val outcome: String,
    val detail: String
)
