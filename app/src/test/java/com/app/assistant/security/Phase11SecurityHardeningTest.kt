package com.app.assistant.security

import com.app.assistant.common.RedactingLogger
import com.app.assistant.domain.PendingActionRequest
import com.app.assistant.domain.SecurityPolicyConfig
import com.app.assistant.domain.SupportedActionType
import com.app.assistant.repository.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Phase11SecurityHardeningTest {

    @Test
    fun redactingLogger_scrubsSecretsEmailsAndPhonesWhileKeepingDiagnostics() {
        val sample = buildString {
            append("provider=GROQ HTTP 429 ")
            append("openai=sk-proj-1234567890abcdef ")
            append("anthropic=sk-ant-api03-abcdef123456 ")
            append("groq=gsk_1234567890abcdef ")
            append("gemini=https://generativelanguage.googleapis.com/v1?key=AIzaSyTestKey123456789 ")
            append("bearer=Bearer eyJhbGciOiJIUzI1NiJ9.abcdef ")
            append("x-api-key: secret-header-value-999 ")
            append("email=owner@example.org ")
            append("phone=+91 98765 43210")
        }
        val redacted = RedactingLogger.redact(sample)
        assertTrue("Diagnostics should remain", redacted.contains("provider=GROQ HTTP 429"))
        assertFalse(redacted.contains("sk-proj-1234567890abcdef"))
        assertFalse(redacted.contains("sk-ant-api03-abcdef123456"))
        assertFalse(redacted.contains("gsk_1234567890abcdef"))
        assertFalse(redacted.contains("AIzaSyTestKey123456789"))
        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiJ9.abcdef"))
        assertFalse(redacted.contains("secret-header-value-999"))
        assertFalse(redacted.contains("owner@example.org"))
        assertFalse(redacted.contains("98765 43210"))
        assertTrue(redacted.contains("[REDACTED_KEY]"))
        assertTrue(redacted.contains("[REDACTED_EMAIL]"))
        assertTrue(redacted.contains("[REDACTED_PHONE]"))
    }

    @Test
    fun challengePhraseGenerator_variesDistinctPrompts_andNeverGrantsAuthorizationAlone() {
        assertEquals(512, ChallengePhraseGenerator.vocabularyCount)
        var prev: String? = null
        repeat(20) {
            val next = ChallengePhraseGenerator.nextDistinctPhrase(prev)
            assertEquals(3, next.split(" ").size)
            assertNotEquals("Consecutive challenge phrase must change", prev, next)
            prev = next
        }

        // Generating a challenge phrase NEVER satisfies ActionAuthorizationEngine on its own
        val engine = ActionAuthorizationEngine(
            policyProvider = { SecurityPolicyConfig(voiceAuthEnabled = true, biometricFallbackEnabled = true) },
            isVoiceAuthConfigured = { true },
            getLockoutRemainingSeconds = { 0L }
        )
        val req = PendingActionRequest(
            id = "req-phrase-test",
            actionType = SupportedActionType.CALL,
            title = "Call Leela",
            description = "Place call",
            targetLabel = "Leela"
        )
        val decision = engine.evaluate(req, isExplicitlyConfirmed = false)
        assertTrue("Expected NeedsOwnerVerification, got $decision", decision is AuthorizationDecision.NeedsOwnerVerification)
    }

    @Test
    fun settingsRepository_exposesSingletonGetInstance_andProductionSitesReuseIt() {
        val getInstanceMethod = SettingsRepository.Companion::class.java.getMethod(
            "getInstance",
            android.content.Context::class.java
        )
        assertEquals(SettingsRepository::class.java, getInstanceMethod.returnType)

        val srcRoot = listOf(
            File("src/main/java/com/app/assistant"),
            File("app/src/main/java/com/app/assistant")
        ).firstOrNull { it.exists() } ?: error("Source root not found")

        val directCalls = srcRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "SettingsRepository.kt" }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { idx, line ->
                    if (Regex("SettingsRepository\\(").containsMatchIn(line)) {
                        "${file.name}:${idx + 1}: ${line.trim()}"
                    } else null
                }
            }
            .toList()
        assertTrue("Unexpected direct SettingsRepository(...) calls: $directCalls", directCalls.isEmpty())
    }
}
