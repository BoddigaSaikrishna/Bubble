package com.app.assistant.security

import com.app.assistant.domain.SecurityPolicyConfig

/**
 * Detects whether a proposed [SecurityPolicyConfig] change weakens device protection.
 * Weakening edits in Security Settings require Android BiometricPrompt when available.
 */
object SecurityPolicyGuard {

    private const val FLOAT_EPSILON = 0.005f

    fun isWeakeningChange(
        previous: SecurityPolicyConfig,
        next: SecurityPolicyConfig
    ): Boolean {
        if (previous.voiceAuthEnabled && !next.voiceAuthEnabled) return true
        if (previous.antiSpoofEnabled && !next.antiSpoofEnabled) return true
        if (previous.requireNeuralPad && !next.requireNeuralPad) return true
        if (previous.biometricFallbackEnabled && !next.biometricFallbackEnabled) return true
        if (previous.requireStrongBiometricOnly && !next.requireStrongBiometricOnly) return true
        if (!previous.allowDeviceCredentialFallback && next.allowDeviceCredentialFallback) return true
        if (previous.requireConfirmationForCalls && !next.requireConfirmationForCalls) return true
        if (previous.requireConfirmationForSms && !next.requireConfirmationForSms) return true
        if (previous.requireConfirmationForAppLaunch && !next.requireConfirmationForAppLaunch) return true
        if (previous.requireAuthForNavigationAndAlarms && !next.requireAuthForNavigationAndAlarms) return true

        if (next.similarityThreshold + FLOAT_EPSILON < previous.similarityThreshold) return true
        if (next.antiSpoofSensitivity + FLOAT_EPSILON < previous.antiSpoofSensitivity) return true
        if (next.maxFailedAttempts > previous.maxFailedAttempts) return true
        if (next.lockoutCooldownSeconds < previous.lockoutCooldownSeconds) return true

        return false
    }
}
