package com.app.assistant.security

import com.app.assistant.domain.BiometricPromptState
import com.app.assistant.domain.PendingActionRequest
import com.app.assistant.domain.SecurityAuditEntry
import com.app.assistant.domain.SecurityPolicyConfig
import com.app.assistant.domain.SupportedActionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionAuthorizationAndBiometricTest {

    @Test
    fun nonSensitiveActions_areAllowedWithoutAuthOrConfirmation() {
        val engine = engine(policy = SecurityPolicyConfig(voiceAuthEnabled = true))

        listOf(
            SupportedActionType.PLAY_MUSIC,
            SupportedActionType.GET_WEATHER,
            SupportedActionType.GENERAL_CHAT
        ).forEach { type ->
            val decision = engine.evaluate(request(type))
            assertTrue("Expected Allowed for $type but got $decision", decision is AuthorizationDecision.Allowed)
        }
    }

    @Test
    fun sensitiveActions_requireOwnerVerificationWhenUnverified() {
        val engine = engine(
            policy = SecurityPolicyConfig(voiceAuthEnabled = true, biometricFallbackEnabled = true),
            voiceConfigured = true
        )

        listOf(
            SupportedActionType.CALL,
            SupportedActionType.SEND_SMS,
            SupportedActionType.OPEN_APP,
            SupportedActionType.READ_NOTIFICATIONS,
            SupportedActionType.SAVE_MEMORY,
            SupportedActionType.SET_ALARM,
            SupportedActionType.SET_REMINDER,
            SupportedActionType.NAVIGATE
        ).forEach { type ->
            val decision = engine.evaluate(request(type))
            assertTrue("Expected NeedsOwnerVerification for $type", decision is AuthorizationDecision.NeedsOwnerVerification)
            val needs = decision as AuthorizationDecision.NeedsOwnerVerification
            assertTrue(needs.canRunVoiceAuth)
            assertTrue(needs.allowBiometricFallback)
            assertFalse(needs.pendingRequest.isAuthorized)
        }
    }

    @Test
    fun alarmsAndNavigation_respectPolicyToggle() {
        val engine = engine(
            policy = SecurityPolicyConfig(voiceAuthEnabled = true, requireAuthForNavigationAndAlarms = false),
            voiceConfigured = true
        )

        assertTrue(engine.evaluate(request(SupportedActionType.SET_ALARM)) is AuthorizationDecision.Allowed)
        assertTrue(engine.evaluate(request(SupportedActionType.SET_REMINDER)) is AuthorizationDecision.Allowed)
        assertTrue(engine.evaluate(request(SupportedActionType.NAVIGATE)) is AuthorizationDecision.Allowed)
        // CALL remains gated even when alarms/navigation auth is disabled
        assertTrue(engine.evaluate(request(SupportedActionType.CALL)) is AuthorizationDecision.NeedsOwnerVerification)
    }

    @Test
    fun unconfiguredVoiceAuth_failsClosedWhenBiometricFallbackDisabled() {
        val engine = engine(
            policy = SecurityPolicyConfig(voiceAuthEnabled = true, biometricFallbackEnabled = false),
            voiceConfigured = false
        )

        val decision = engine.evaluate(request(SupportedActionType.CALL))
        assertTrue(decision is AuthorizationDecision.Denied)
    }

    @Test
    fun unconfiguredVoiceAuth_offersBiometricFallbackWhenEnabled() {
        val engine = engine(
            policy = SecurityPolicyConfig(voiceAuthEnabled = true, biometricFallbackEnabled = true),
            voiceConfigured = false
        )

        val decision = engine.evaluate(request(SupportedActionType.SEND_SMS))
        assertTrue(decision is AuthorizationDecision.NeedsOwnerVerification)
        val needs = decision as AuthorizationDecision.NeedsOwnerVerification
        assertFalse(needs.canRunVoiceAuth)
        assertTrue(needs.allowBiometricFallback)
    }

    @Test
    fun lockout_blocksVoiceAuthAndDeniesIfBiometricDisabled() {
        val engineNoBio = engine(
            policy = SecurityPolicyConfig(voiceAuthEnabled = true, biometricFallbackEnabled = false),
            voiceConfigured = true,
            lockoutSeconds = 45L
        )
        assertTrue(engineNoBio.evaluate(request(SupportedActionType.CALL)) is AuthorizationDecision.Denied)

        val engineWithBio = engine(
            policy = SecurityPolicyConfig(voiceAuthEnabled = true, biometricFallbackEnabled = true),
            voiceConfigured = true,
            lockoutSeconds = 45L
        )
        val decision = engineWithBio.evaluate(request(SupportedActionType.CALL))
        assertTrue(decision is AuthorizationDecision.NeedsOwnerVerification)
        val needs = decision as AuthorizationDecision.NeedsOwnerVerification
        assertTrue(needs.isLockedOut)
        assertEquals(45L, needs.lockoutRemainingSeconds)
        assertFalse(needs.canRunVoiceAuth)
        assertTrue(needs.allowBiometricFallback)
    }

    @Test
    fun actionBoundGrant_isSingleUseExpiresAndInvalidatesOnLockoutOrRevoke() {
        var nowMs = 1_000L
        var lockoutSec = 0L
        val engine = ActionAuthorizationEngine(
            policyProvider = { SecurityPolicyConfig(voiceAuthEnabled = true, requireConfirmationForCalls = false) },
            isVoiceAuthConfigured = { true },
            getLockoutRemainingSeconds = { lockoutSec },
            clockMs = { nowMs },
            grantTtlMs = 30_000L
        )

        val alarmReq = request(SupportedActionType.SET_ALARM, target = "6:00 AM")
        assertFalse(engine.hasGrantForAction(alarmReq))
        assertTrue(engine.evaluate(alarmReq) is AuthorizationDecision.NeedsOwnerVerification)

        // Single-use consumption
        engine.grantForAction(alarmReq, ActionAuthorizationEngine.SOURCE_VOICE_OWNER)
        assertTrue(engine.hasGrantForAction(alarmReq))
        assertTrue(engine.evaluate(alarmReq) is AuthorizationDecision.Allowed)
        assertFalse(engine.hasGrantForAction(alarmReq))
        assertTrue(engine.evaluate(alarmReq) is AuthorizationDecision.NeedsOwnerVerification)

        // Expiry check
        engine.grantForAction(alarmReq, ActionAuthorizationEngine.SOURCE_VOICE_OWNER)
        nowMs += 31_000L
        assertFalse(engine.hasGrantForAction(alarmReq))
        assertNull(engine.consumeGrantForAction(alarmReq))

        // Lockout invalidates voice grant
        engine.grantForAction(alarmReq, ActionAuthorizationEngine.SOURCE_VOICE_OWNER)
        lockoutSec = 60L
        assertFalse(engine.hasGrantForAction(alarmReq))
        assertNull(engine.consumeGrantForAction(alarmReq))

        // RevokeAll clears biometric grant
        lockoutSec = 0L
        engine.grantForAction(alarmReq, ActionAuthorizationEngine.SOURCE_BIOMETRIC_DEVICE)
        assertTrue(engine.hasGrantForAction(alarmReq))
        engine.revokeAllGrants("Profile deleted.")
        assertFalse(engine.hasGrantForAction(alarmReq))
    }

    @Test
    fun actionBoundGrant_cannotBeReusedAcrossCommandsOrTamperedTargets() {
        val engine = engine(
            policy = SecurityPolicyConfig(voiceAuthEnabled = true, requireConfirmationForCalls = false),
            voiceConfigured = true
        )

        val smsLeela = PendingActionRequest(
            id = "req-1",
            actionType = SupportedActionType.SEND_SMS,
            title = "Send SMS",
            description = "Text Leela",
            targetLabel = "Leela",
            secondaryPayload = "On my way"
        )
        val smsEve = smsLeela.copy(targetLabel = "Eve")
        val tamperedBody = smsLeela.copy(secondaryPayload = "Send \$500")
        val differentAction = smsLeela.copy(actionType = SupportedActionType.CALL)
        val unrelatedId = smsLeela.copy(id = "req-2")

        // Cross-command (different id)
        engine.grantForAction(smsLeela, ActionAuthorizationEngine.SOURCE_VOICE_OWNER)
        assertNull(engine.consumeGrantForAction(unrelatedId))
        assertTrue(engine.hasGrantForAction(smsLeela))

        // Target tampering (same id, different recipient)
        assertNull(engine.consumeGrantForAction(smsEve))
        assertFalse(engine.hasGrantForAction(smsLeela)) // consumed/burned on mismatch

        // Payload tampering (same id, different message body)
        engine.grantForAction(smsLeela, ActionAuthorizationEngine.SOURCE_BIOMETRIC_DEVICE)
        assertNull(engine.consumeGrantForAction(tamperedBody))

        // Action type tampering
        engine.grantForAction(smsLeela, ActionAuthorizationEngine.SOURCE_BIOMETRIC_DEVICE)
        assertNull(engine.consumeGrantForAction(differentAction))

        // Exact match succeeds once
        engine.grantForAction(smsLeela, ActionAuthorizationEngine.SOURCE_VOICE_OWNER)
        assertNotNull(engine.consumeGrantForAction(smsLeela))
        assertNull(engine.consumeGrantForAction(smsLeela))
    }

    @Test
    fun confirmationWorkflow_enforcedIndependentlyAfterConsumingActionGrant() {
        val policy = SecurityPolicyConfig(
            voiceAuthEnabled = true,
            requireConfirmationForCalls = true,
            requireConfirmationForSms = true,
            requireConfirmationForAppLaunch = true
        )
        val engine = engine(policy = policy, voiceConfigured = true)

        val callReq = request(SupportedActionType.CALL)
        engine.grantForAction(callReq, ActionAuthorizationEngine.SOURCE_BIOMETRIC_DEVICE)
        val callNeedsConfirm = engine.evaluate(callReq, isExplicitlyConfirmed = false)
        assertTrue(callNeedsConfirm is AuthorizationDecision.NeedsConfirmation)
        assertEquals(
            ActionAuthorizationEngine.SOURCE_BIOMETRIC_DEVICE,
            (callNeedsConfirm as AuthorizationDecision.NeedsConfirmation).pendingRequest.authorizationSource
        )
        // Re-evaluating with isExplicitlyConfirmed=true requires its own fresh grant because prior grant was single-use
        assertTrue(engine.evaluate(callReq, isExplicitlyConfirmed = true) is AuthorizationDecision.NeedsOwnerVerification)
        engine.grantForAction(callReq, ActionAuthorizationEngine.SOURCE_BIOMETRIC_DEVICE)
        assertTrue(engine.evaluate(callReq, isExplicitlyConfirmed = true) is AuthorizationDecision.Allowed)

        val smsReq = request(SupportedActionType.SEND_SMS)
        engine.grantForAction(smsReq, ActionAuthorizationEngine.SOURCE_VOICE_OWNER)
        assertTrue(engine.evaluate(smsReq, isExplicitlyConfirmed = false) is AuthorizationDecision.NeedsConfirmation)

        val openReq = request(SupportedActionType.OPEN_APP)
        engine.grantForAction(openReq, ActionAuthorizationEngine.SOURCE_VOICE_OWNER)
        assertTrue(engine.evaluate(openReq, isExplicitlyConfirmed = false) is AuthorizationDecision.NeedsConfirmation)

        val alarmReq = request(SupportedActionType.SET_ALARM)
        engine.grantForAction(alarmReq, ActionAuthorizationEngine.SOURCE_VOICE_OWNER)
        assertTrue(engine.evaluate(alarmReq, isExplicitlyConfirmed = false) is AuthorizationDecision.Allowed)
    }

    @Test(expected = IllegalArgumentException::class)
    fun grantForAction_rejectsUntrustedAuthorizationSource() {
        val engine = engine(policy = SecurityPolicyConfig())
        engine.grantForAction(request(SupportedActionType.CALL), "LLM_SAID_OK")
    }

    @Test
    fun parseAllowlistedAction_rejectsArbitraryOrUnknownCommands() {
        val engine = engine(policy = SecurityPolicyConfig())
        assertEquals(SupportedActionType.CALL, engine.parseAllowlistedAction("call"))
        assertEquals(SupportedActionType.SEND_SMS, engine.parseAllowlistedAction(" SEND_SMS "))
        assertNull(engine.parseAllowlistedAction("EXEC_SHELL"))
        assertNull(engine.parseAllowlistedAction("DELETE_FILES"))
        assertNull(engine.parseAllowlistedAction(""))
    }

    @Test
    fun biometricOutcomeMapping_preservesSuccessFailureLockoutCancelAndUnavailable() {
        assertTrue(AndroidBiometricAuthManager.mapOutcomeToState(BiometricOutcome.Success) is BiometricPromptState.Succeeded)
        assertTrue(AndroidBiometricAuthManager.mapOutcomeToState(BiometricOutcome.Cancelled) is BiometricPromptState.Cancelled)

        val failed = AndroidBiometricAuthManager.mapOutcomeToState(BiometricOutcome.Failed("No match", isLockout = false))
        assertTrue(failed is BiometricPromptState.Failed && !failed.isLockout)

        val lockout = AndroidBiometricAuthManager.mapOutcomeToState(BiometricOutcome.Failed("Too many attempts", isLockout = true))
        assertTrue(lockout is BiometricPromptState.Failed && lockout.isLockout)

        val unavailable = AndroidBiometricAuthManager.mapOutcomeToState(BiometricOutcome.Unavailable("No biometric enrolled"))
        assertTrue(unavailable is BiometricPromptState.Unavailable)
    }

    @Test
    fun securityAuditLog_capsSizeAndPrependsNewestFirst() {
        val log = SecurityAuditLog(maxEntries = 3)
        repeat(5) { idx ->
            log.append(
                SecurityAuditEntry(
                    id = idx.toLong(),
                    timestampMillis = 1_000L + idx,
                    eventType = "AUTH_GATE",
                    outcome = "EVENT_$idx",
                    detail = "detail $idx"
                )
            )
        }
        val entries = log.entries.value
        assertEquals(3, entries.size)
        assertEquals("EVENT_4", entries[0].outcome)
        assertEquals("EVENT_2", entries[2].outcome)

        log.clear()
        assertTrue(log.entries.value.isEmpty())
    }

    @Test
    fun endToEndFlow_voiceAuthFailureToBiometricFallbackToConfirmation() {
        val audit = SecurityAuditLog(maxEntries = 20)
        val engine = ActionAuthorizationEngine(
            policyProvider = { SecurityPolicyConfig(voiceAuthEnabled = true, biometricFallbackEnabled = true, requireConfirmationForCalls = true) },
            isVoiceAuthConfigured = { true },
            getLockoutRemainingSeconds = { 0L },
            onAuditEvent = { audit.append(it) }
        )

        val callReq = request(SupportedActionType.CALL, title = "Outgoing Phone Call")
        assertTrue(engine.evaluate(callReq) is AuthorizationDecision.NeedsOwnerVerification)

        // Voice rejected (no grant minted) -> STILL blocked
        assertTrue(engine.evaluate(callReq) is AuthorizationDecision.NeedsOwnerVerification)

        // Biometric fallback succeeds for exact request -> moves to explicit confirmation
        engine.grantForAction(callReq, ActionAuthorizationEngine.SOURCE_BIOMETRIC_DEVICE)
        val step3 = engine.evaluate(callReq, isExplicitlyConfirmed = false)
        assertTrue(step3 is AuthorizationDecision.NeedsConfirmation)
        assertEquals(
            ActionAuthorizationEngine.SOURCE_BIOMETRIC_DEVICE,
            (step3 as AuthorizationDecision.NeedsConfirmation).pendingRequest.authorizationSource
        )
        assertTrue(audit.entries.value.isNotEmpty())
    }

    private fun engine(
        policy: SecurityPolicyConfig,
        voiceConfigured: Boolean = true,
        lockoutSeconds: Long = 0L
    ) = ActionAuthorizationEngine(
        policyProvider = { policy },
        isVoiceAuthConfigured = { voiceConfigured },
        getLockoutRemainingSeconds = { lockoutSeconds }
    )

    private fun request(
        actionType: SupportedActionType,
        title: String = actionType.name,
        target: String = "Target"
    ) = PendingActionRequest(
        id = "req-${actionType.name}",
        actionType = actionType,
        title = title,
        description = "Test action",
        targetLabel = target
    )
}
