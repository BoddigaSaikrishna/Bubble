package com.app.assistant.security

import com.app.assistant.domain.PendingActionRequest
import com.app.assistant.domain.SecurityAuditEntry
import com.app.assistant.domain.SecurityPolicyConfig
import com.app.assistant.domain.SupportedActionType
import java.security.MessageDigest

/**
 * Single-use authorization grant cryptographically bound to one exact pending action
 * (`requestId`, `actionType`, and SHA-256 digest of `targetLabel|secondaryPayload`).
 * Prevents reusing authorization from one command/session to approve another command.
 */
data class ActionAuthGrant(
    val requestId: String,
    val actionType: SupportedActionType,
    val targetDigest: String,
    val source: String,
    val issuedAtMs: Long,
    val expiresAtMs: Long
)

/**
 * Outcome emitted by [ActionAuthorizationEngine] independently of any AI model.
 */
sealed class AuthorizationDecision {
    data class Allowed(
        val authorizationSource: String,
        val reason: String
    ) : AuthorizationDecision()

    data class NeedsOwnerVerification(
        val pendingRequest: PendingActionRequest,
        val reason: String,
        val canRunVoiceAuth: Boolean,
        val allowBiometricFallback: Boolean,
        val isLockedOut: Boolean = false,
        val lockoutRemainingSeconds: Long = 0L
    ) : AuthorizationDecision()

    data class NeedsConfirmation(
        val pendingRequest: PendingActionRequest,
        val reason: String
    ) : AuthorizationDecision()

    data class Denied(
        val reason: String
    ) : AuthorizationDecision()
}

/**
 * Deterministic, AI-independent, action-bound authorization & explicit-confirmation engine.
 *
 * Security invariants:
 * - Only actions in [SupportedActionType] are evaluated.
 * - NO broad reusable owner lease for sensitive actions: every authorization grant is bound
 *   strictly to `(requestId, actionType, targetDigest)` and consumed on first use.
 * - Fails closed when voice auth is not configured or locked out AND biometric fallback is off.
 * - Explicit confirmation rules (calls, SMS, app launches) apply independently even after auth.
 */
class ActionAuthorizationEngine(
    private val policyProvider: () -> SecurityPolicyConfig,
    private val isVoiceAuthConfigured: () -> Boolean,
    private val getLockoutRemainingSeconds: () -> Long,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val grantTtlMs: Long = DEFAULT_GRANT_TTL_MS,
    private val onAuditEvent: ((SecurityAuditEntry) -> Unit)? = null
) {
    private val activeGrants = mutableMapOf<String, ActionAuthGrant>()
    private var auditSeq: Long = 10_000L

    /**
     * Mints a single-use grant bound strictly to [request] and [source].
     */
    @Synchronized
    fun grantForAction(request: PendingActionRequest, source: String): ActionAuthGrant {
        require(source == SOURCE_VOICE_OWNER || source == SOURCE_BIOMETRIC_DEVICE) {
            "Untrusted authorization source: $source"
        }
        val now = clockMs()
        pruneExpired(now)
        val grant = ActionAuthGrant(
            requestId = request.id,
            actionType = request.actionType,
            targetDigest = computeTargetDigest(request),
            source = source,
            issuedAtMs = now,
            expiresAtMs = now + grantTtlMs
        )
        activeGrants[request.id] = grant
        audit("AUTH_GRANT", "ISSUED", "action=${request.actionType.name} source=$source")
        return grant
    }

    /**
     * Consumes and validates an action-bound grant for [request]. Returns null if missing,
     * expired, mismatched in actionType or target digest, or invalidated by lockout.
     */
    @Synchronized
    fun consumeGrantForAction(request: PendingActionRequest): ActionAuthGrant? {
        val now = clockMs()
        pruneExpired(now)
        val grant = activeGrants.remove(request.id) ?: return null
        if (grant.actionType != request.actionType) {
            audit("AUTH_GRANT", "MISMATCH_ACTION", "expected=${grant.actionType.name} got=${request.actionType.name}")
            return null
        }
        if (grant.targetDigest != computeTargetDigest(request)) {
            audit("AUTH_GRANT", "MISMATCH_TARGET", "action=${request.actionType.name}")
            return null
        }
        if (grant.source == SOURCE_VOICE_OWNER && getLockoutRemainingSeconds() > 0L) {
            audit("AUTH_GRANT", "REVOKED_LOCKOUT", "action=${request.actionType.name}")
            return null
        }
        audit("AUTH_GRANT", "CONSUMED", "action=${request.actionType.name} source=${grant.source}")
        return grant
    }

    @Synchronized
    fun hasGrantForAction(request: PendingActionRequest): Boolean {
        val now = clockMs()
        pruneExpired(now)
        val grant = activeGrants[request.id] ?: return false
        return grant.actionType == request.actionType &&
            grant.targetDigest == computeTargetDigest(request) &&
            !(grant.source == SOURCE_VOICE_OWNER && getLockoutRemainingSeconds() > 0L)
    }

    @Synchronized
    fun revokeAllGrants(reason: String = "Grants cleared.") {
        activeGrants.clear()
        audit("AUTH_GRANT", "REVOKED_ALL", reason)
    }

    /**
     * Evaluates whether [request] may run now, requires fresh owner verification, requires
     * explicit confirmation, or must be denied (fail closed).
     */
    @Synchronized
    fun evaluate(
        request: PendingActionRequest,
        isExplicitlyConfirmed: Boolean = false
    ): AuthorizationDecision {
        val policy = policyProvider()
        val needsAuth = requiresOwnerAuth(request.actionType, policy)
        val needsConfirm = requiresExplicitConfirmation(request.actionType, policy)

        if (!needsAuth) {
            return if (needsConfirm && !isExplicitlyConfirmed) {
                val pending = request.copy(
                    requiresBiometricOrVoiceAuth = false,
                    requiresExplicitConfirmation = true,
                    isAuthorized = true,
                    authorizationSource = SOURCE_POLICY_ALLOW
                )
                audit("AUTH_GATE", "CONFIRM_REQUIRED", "action=${request.actionType.name}")
                AuthorizationDecision.NeedsConfirmation(
                    pendingRequest = pending,
                    reason = "Confirm ${request.title.lowercase()} before continuing."
                )
            } else {
                audit("AUTH_GATE", "ALLOWED", "action=${request.actionType.name} source=$SOURCE_POLICY_ALLOW")
                AuthorizationDecision.Allowed(
                    authorizationSource = SOURCE_POLICY_ALLOW,
                    reason = "Action permitted under current security policy."
                )
            }
        }

        // Strict action-bound grant check (no cross-command reuse!).
        val validGrant = consumeGrantForAction(request)
        if (validGrant == null) {
            val lockoutSec = getLockoutRemainingSeconds().coerceAtLeast(0L)
            val voiceReady = isVoiceAuthConfigured()
            val canRunVoice = voiceReady && lockoutSec <= 0L
            val allowBiometric = policy.biometricFallbackEnabled

            if (!canRunVoice && !allowBiometric) {
                val reason = if (lockoutSec > 0L) {
                    "Voice security cooldown active (${lockoutSec}s remaining) and biometric fallback is disabled."
                } else {
                    "Owner voice auth is not configured and biometric fallback is disabled. Sensitive action blocked."
                }
                audit("AUTH_GATE", "DENIED", "action=${request.actionType.name} reason=$reason")
                return AuthorizationDecision.Denied(reason)
            }

            val reason = when {
                lockoutSec > 0L ->
                    "Voice cooldown active (${lockoutSec}s remaining). Authenticate with device biometric or screen lock to continue."
                !voiceReady ->
                    "Owner voice verification is not configured yet. Verify with device biometric/credential or enroll your voice."
                else ->
                    "Fresh owner voice verification or device biometric is required specifically for ${request.title.lowercase()}."
            }
            val pending = request.copy(
                requiresBiometricOrVoiceAuth = true,
                requiresExplicitConfirmation = needsConfirm,
                isAuthorized = false,
                authorizationSource = null
            )
            audit("AUTH_GATE", "AUTH_REQUIRED", "action=${request.actionType.name} voiceReady=$canRunVoice bio=$allowBiometric lockout=$lockoutSec")
            return AuthorizationDecision.NeedsOwnerVerification(
                pendingRequest = pending,
                reason = reason,
                canRunVoiceAuth = canRunVoice,
                allowBiometricFallback = allowBiometric,
                isLockedOut = lockoutSec > 0L,
                lockoutRemainingSeconds = lockoutSec
            )
        }

        // Valid action-bound grant consumed; enforce explicit confirmation independently if configured.
        if (needsConfirm && !isExplicitlyConfirmed) {
            val pending = request.copy(
                requiresBiometricOrVoiceAuth = false,
                requiresExplicitConfirmation = true,
                isAuthorized = true,
                authorizationSource = validGrant.source
            )
            audit("AUTH_GATE", "CONFIRM_REQUIRED", "action=${request.actionType.name} source=${validGrant.source}")
            return AuthorizationDecision.NeedsConfirmation(
                pendingRequest = pending,
                reason = "Confirm ${request.title.lowercase()} before BUBBLY executes it."
            )
        }

        audit("AUTH_GATE", "ALLOWED", "action=${request.actionType.name} source=${validGrant.source} confirmed=$isExplicitlyConfirmed")
        return AuthorizationDecision.Allowed(
            authorizationSource = validGrant.source,
            reason = "Authorized via ${displaySource(validGrant.source)}."
        )
    }

    fun requiresOwnerAuth(actionType: SupportedActionType, policy: SecurityPolicyConfig): Boolean {
        if (!policy.voiceAuthEnabled) return false
        return when (actionType) {
            SupportedActionType.CALL,
            SupportedActionType.SEND_SMS,
            SupportedActionType.READ_NOTIFICATIONS,
            SupportedActionType.SAVE_MEMORY,
            SupportedActionType.OPEN_APP -> true
            SupportedActionType.SET_ALARM,
            SupportedActionType.SET_REMINDER,
            SupportedActionType.ADD_CALENDAR_EVENT,
            SupportedActionType.NAVIGATE -> policy.requireAuthForNavigationAndAlarms
            SupportedActionType.OPEN_SETTING,
            SupportedActionType.MEDIA_CONTROL,
            SupportedActionType.PLAY_MUSIC,
            SupportedActionType.GET_WEATHER,
            SupportedActionType.GENERAL_CHAT -> false
        }
    }

    fun requiresExplicitConfirmation(
        actionType: SupportedActionType,
        policy: SecurityPolicyConfig
    ): Boolean = when (actionType) {
        SupportedActionType.CALL -> policy.requireConfirmationForCalls
        SupportedActionType.SEND_SMS -> policy.requireConfirmationForSms
        SupportedActionType.OPEN_APP -> policy.requireConfirmationForAppLaunch
        else -> actionType.defaultRequiresConfirmation
    }

    fun parseAllowlistedAction(rawName: String): SupportedActionType? =
        SupportedActionType.entries.firstOrNull { it.name.equals(rawName.trim(), ignoreCase = true) }

    private fun pruneExpired(nowMs: Long) {
        val it = activeGrants.entries.iterator()
        while (it.hasNext()) {
            val g = it.next().value
            if (nowMs > g.expiresAtMs || nowMs < g.issuedAtMs) {
                it.remove()
            }
        }
    }

    private fun audit(eventType: String, outcome: String, detail: String) {
        onAuditEvent?.invoke(
            SecurityAuditEntry(
                id = auditSeq++,
                timestampMillis = clockMs(),
                eventType = eventType,
                outcome = outcome,
                detail = detail
            )
        )
    }

    companion object {
        const val SOURCE_VOICE_OWNER = "VOICE_OWNER"
        const val SOURCE_BIOMETRIC_DEVICE = "BIOMETRIC_DEVICE"
        const val SOURCE_POLICY_ALLOW = "POLICY_ALLOW"
        const val DEFAULT_GRANT_TTL_MS = 30_000L

        fun computeTargetDigest(request: PendingActionRequest): String {
            val material = "${request.actionType.name}|${request.targetLabel}|${request.secondaryPayload.orEmpty()}"
            val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun displaySource(source: String?): String = when (source) {
            SOURCE_VOICE_OWNER -> "Owner Voice Verification"
            SOURCE_BIOMETRIC_DEVICE -> "Enrolled Device Biometric / Credential"
            SOURCE_POLICY_ALLOW -> "Policy Allowed"
            else -> "Pending Verification"
        }
    }
}
