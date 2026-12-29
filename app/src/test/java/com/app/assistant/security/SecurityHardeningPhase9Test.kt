package com.app.assistant.security

import com.app.assistant.common.RedactingLogger
import com.app.assistant.domain.SecurityPolicyConfig
import com.app.assistant.voice.VoiceErrorMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityHardeningPhase9Test {

    @Test
    fun securityPolicyGuard_flagsOnlyWeakeningChanges() {
        val base = SecurityPolicyConfig(
            voiceAuthEnabled = true,
            similarityThreshold = 0.65f,
            antiSpoofEnabled = true,
            antiSpoofSensitivity = 0.55f,
            maxFailedAttempts = 3,
            lockoutCooldownSeconds = 60,
            biometricFallbackEnabled = true,
            requireConfirmationForCalls = true,
            requireConfirmationForSms = true,
            requireConfirmationForAppLaunch = false,
            requireAuthForNavigationAndAlarms = true
        )

        // Identical or tightening changes must NOT require weakening guard
        assertFalse(SecurityPolicyGuard.isWeakeningChange(base, base))
        assertFalse(SecurityPolicyGuard.isWeakeningChange(base, base.copy(similarityThreshold = 0.72f)))
        assertFalse(SecurityPolicyGuard.isWeakeningChange(base, base.copy(antiSpoofSensitivity = 0.70f)))
        assertFalse(SecurityPolicyGuard.isWeakeningChange(base, base.copy(maxFailedAttempts = 2)))
        assertFalse(SecurityPolicyGuard.isWeakeningChange(base, base.copy(lockoutCooldownSeconds = 120)))
        assertFalse(SecurityPolicyGuard.isWeakeningChange(base, base.copy(requireConfirmationForAppLaunch = true)))

        // Weakening changes MUST trigger biometric guard
        assertTrue(SecurityPolicyGuard.isWeakeningChange(base, base.copy(voiceAuthEnabled = false)))
        assertTrue(SecurityPolicyGuard.isWeakeningChange(base, base.copy(antiSpoofEnabled = false)))
        assertTrue(SecurityPolicyGuard.isWeakeningChange(base.copy(requireNeuralPad = true), base.copy(requireNeuralPad = false)))
        assertTrue(SecurityPolicyGuard.isWeakeningChange(base, base.copy(biometricFallbackEnabled = false)))
        assertTrue(SecurityPolicyGuard.isWeakeningChange(base.copy(requireStrongBiometricOnly = true), base.copy(requireStrongBiometricOnly = false)))
        assertTrue(SecurityPolicyGuard.isWeakeningChange(base.copy(allowDeviceCredentialFallback = false), base.copy(allowDeviceCredentialFallback = true)))
        assertFalse(SecurityPolicyGuard.isWeakeningChange(base.copy(allowDeviceCredentialFallback = true), base.copy(allowDeviceCredentialFallback = false)))
        assertTrue(SecurityPolicyGuard.isWeakeningChange(base, base.copy(requireConfirmationForCalls = false)))
        assertTrue(SecurityPolicyGuard.isWeakeningChange(base, base.copy(requireConfirmationForSms = false)))
        assertTrue(SecurityPolicyGuard.isWeakeningChange(base, base.copy(requireAuthForNavigationAndAlarms = false)))
        assertTrue(SecurityPolicyGuard.isWeakeningChange(base, base.copy(similarityThreshold = 0.55f)))
        assertTrue(SecurityPolicyGuard.isWeakeningChange(base, base.copy(antiSpoofSensitivity = 0.40f)))
        assertTrue(SecurityPolicyGuard.isWeakeningChange(base, base.copy(maxFailedAttempts = 5)))
        assertTrue(SecurityPolicyGuard.isWeakeningChange(base, base.copy(lockoutCooldownSeconds = 30)))
    }

    @Test
    fun redactingLogger_redactsApiKeysQueryKeysBearerAndPhoneNumbers() {
        val raw = "Failed calling https://generativelanguage.googleapis.com/v1beta/models?key=AIzaSySecret1234567890 " +
            "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.secret " +
            "openai=sk-projAbCdEf12345678 groq=gsk_testSecret98765432 phone=+91 98765-43210 status=401"
        val redacted = RedactingLogger.redact(raw)

        assertFalse(redacted.contains("AIzaSySecret1234567890"))
        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiJ9.secret"))
        assertFalse(redacted.contains("sk-projAbCdEf12345678"))
        assertFalse(redacted.contains("gsk_testSecret98765432"))
        assertFalse(redacted.contains("98765-43210"))
        assertTrue(redacted.contains("[REDACTED_KEY]"))
        assertTrue(redacted.contains("[REDACTED_PHONE]"))
        assertTrue(redacted.contains("status=401"))
    }

    @Test
    fun defaultSecurityPolicy_startsFailClosedAndConfirmationSafe() {
        val defaults = SecurityPolicyConfig()
        assertTrue(defaults.voiceAuthEnabled)
        assertTrue(defaults.antiSpoofEnabled)
        assertTrue(defaults.requireConfirmationForCalls)
        assertTrue(defaults.requireConfirmationForSms)
        assertTrue(defaults.requireAuthForNavigationAndAlarms)
        assertEquals(3, defaults.maxFailedAttempts)
        assertEquals(60, defaults.lockoutCooldownSeconds)
    }

    @Test
    fun voiceErrorMapper_handlesPermissionNetworkAndUnknownCodesSafely() {
        assertFalse(VoiceErrorMapper.isRetriableInHandsFree(9)) // ERROR_INSUFFICIENT_PERMISSIONS
        assertTrue(VoiceErrorMapper.describeSpeechError(9).contains("permission", ignoreCase = true))
        assertTrue(VoiceErrorMapper.describeSpeechError(2).contains("network", ignoreCase = true))
        assertTrue(VoiceErrorMapper.describeSpeechError(999).isNotBlank())
    }
}
