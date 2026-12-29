package com.app.assistant.security

import com.app.assistant.common.AppResult
import com.app.assistant.common.RedactingLogger
import com.app.assistant.domain.SecurityAuditEntry
import com.app.assistant.domain.SecurityPolicyConfig
import com.app.assistant.domain.VoiceAuthDecision
import com.app.assistant.repository.SettingsRepository
import java.util.ArrayDeque

/**
 * Persistence abstraction for voice authentication policy, failed-attempt counters, and cooldown state.
 */
interface VoiceAuthStateStore {
    fun getPolicy(): SecurityPolicyConfig
    fun getFailedAttempts(): Int
    fun setFailedAttempts(count: Int)
    fun getLockoutUntilMs(): Long
    fun setLockoutUntilMs(timestampMs: Long)
}

class SettingsVoiceAuthStateStore(
    private val settingsRepository: SettingsRepository
) : VoiceAuthStateStore {
    override fun getPolicy(): SecurityPolicyConfig = settingsRepository.getSecurityPolicy()
    override fun getFailedAttempts(): Int = settingsRepository.getFailedAuthAttempts()
    override fun setFailedAttempts(count: Int) = settingsRepository.setFailedAuthAttempts(count)
    override fun getLockoutUntilMs(): Long = settingsRepository.getLockoutUntilTimestamp()
    override fun setLockoutUntilMs(timestampMs: Long) = settingsRepository.setLockoutUntilTimestamp(timestampMs)
}

/**
 * Independent, fail-closed owner voice authentication coordinator.
 *
 * Security invariants:
 * - Never trusts speech-to-text transcripts as speaker identity proof.
 * - Never depends on or exposes decisions to any LLM.
 * - Always denies (`NotConfigured`) when the speaker model or encrypted profile is absent/mismatched.
 * - Blocks low-quality audio, exact/near-duplicate replays, acoustic spoof heuristics, and lockouts.
 * - Never logs raw audio, embeddings, or spoken transcripts.
 */
class VoiceAuthManager(
    private val embeddingEngine: SpeakerEmbeddingEngine,
    private val profileStore: VoiceProfileRepository,
    private val stateStore: VoiceAuthStateStore,
    private val isModelInstalled: () -> Boolean,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val replayHistoryStore: ReplayHistoryRepository? = null,
    private val neuralPadEngine: NeuralPadEngine? = null,
    private val onAuditEvent: ((SecurityAuditEntry) -> Unit)? = null
) {
    private val recentWaveformHashes = ArrayDeque<String>()
    private val recentEmbeddings = ArrayDeque<FloatArray>()
    private var persistentReplayLoaded = false
    private var auditSeq = 1L

    private fun ensureReplayLoaded(now: Long) {
        if (persistentReplayLoaded) return
        persistentReplayLoaded = true
        val persisted = replayHistoryStore?.loadRecent(now).orEmpty()
        for (entry in persisted.reversed()) {
            if (recentWaveformHashes.size >= MAX_REPLAY_MEMORY) recentWaveformHashes.removeFirst()
            recentWaveformHashes.addLast(entry.waveformHash)
            if (recentEmbeddings.size >= MAX_REPLAY_MEMORY) recentEmbeddings.removeFirst()
            recentEmbeddings.addLast(entry.embedding.copyOf())
        }
    }

    /**
     * Checks remaining lockout cooldown in whole seconds, or 0 if not currently locked out.
     */
    fun getRemainingLockoutSeconds(): Long {
        val remainingMs = stateStore.getLockoutUntilMs() - clockMs()
        return if (remainingMs > 0L) (remainingMs + 999L) / 1000L else 0L
    }

    /**
     * Clears in-memory and persistent replay caches (e.g. after deleting or re-enrolling profile).
     */
    @Synchronized
    fun clearReplayHistory() {
        recentWaveformHashes.clear()
        recentEmbeddings.clear()
        persistentReplayLoaded = true
        replayHistoryStore?.clear()
    }

    /**
     * Verifies a fresh 16 kHz mono PCM utterance against the encrypted owner speaker template.
     */
    @Synchronized
    fun verifyOwnerVoice(
        samples: FloatArray,
        sampleRate: Int = 16000
    ): VoiceAuthDecision {
        val now = clockMs()
        ensureReplayLoaded(now)
        val policy = stateStore.getPolicy()

        // 1. Lockout check comes first (fail closed).
        val lockoutRemainingMs = stateStore.getLockoutUntilMs() - now
        if (lockoutRemainingMs > 0L) {
            val remainingSec = (lockoutRemainingMs + 999L) / 1000L
            recordAudit("VOICE_AUTH", "LOCKED_OUT", "Cooldown active (${remainingSec}s remaining).")
            return VoiceAuthDecision.LockedOut(
                cooldownRemainingSeconds = remainingSec,
                failedAttempts = stateStore.getFailedAttempts()
            )
        }

        // 2. Verify speaker model and encrypted owner profile exist and match.
        val modelInstalled = isModelInstalled()
        val profile = if (profileStore.hasProfile()) profileStore.loadProfile() else null
        if (!modelInstalled || profile == null) {
            val reason = when {
                !modelInstalled -> "Speaker verification model is not downloaded."
                else -> "Owner voice profile is not enrolled or failed decryption."
            }
            recordAudit("VOICE_AUTH", "NOT_CONFIGURED", reason)
            return VoiceAuthDecision.NotConfigured(
                reason = reason,
                modelInstalled = modelInstalled,
                profileEnrolled = profile != null
            )
        }

        if (profile.modelId != embeddingEngine.modelId) {
            val reason = "Enrolled voice profile belongs to a different speaker model. Please re-enroll."
            recordAudit("VOICE_AUTH", "MODEL_MISMATCH", reason)
            return VoiceAuthDecision.NotConfigured(
                reason = reason,
                modelInstalled = modelInstalled,
                profileEnrolled = false
            )
        }

        // 3. Reject low-quality audio before running embedding inference.
        val qualityReport = VoiceQualityAndSpoofAnalyzer.analyzeQuality(samples, sampleRate)
        if (!qualityReport.isAcceptable) {
            recordAudit("VOICE_AUTH", "LOW_QUALITY", qualityReport.rejectionReason ?: "Rejected low quality.")
            return VoiceAuthDecision.RejectedLowQuality(qualityReport)
        }

        // 4. Anti-replay & acoustic liveness heuristics (when enabled in policy).
        val waveformHash = VoiceQualityAndSpoofAnalyzer.computeWaveformSha256(samples)
        val spoofReport = if (policy.antiSpoofEnabled) {
            VoiceQualityAndSpoofAnalyzer.analyzeSpoofAndReplay(
                samples = samples,
                sampleRate = sampleRate,
                sensitivity = policy.antiSpoofSensitivity,
                recentWaveformHashes = recentWaveformHashes.toSet(),
                waveformHash = waveformHash
            )
        } else {
            // Even when acoustic heuristics are disabled, exact duplicate replay is always blocked.
            val isExactReplay = waveformHash in recentWaveformHashes
            com.app.assistant.domain.SpoofCheckReport(
                passed = !isExactReplay,
                livenessScore = if (isExactReplay) 0f else 1f,
                zeroCrossingVariance = 0f,
                spectralFlatness = 0f,
                isDuplicateReplay = isExactReplay,
                reason = if (isExactReplay) "Exact audio replay detected." else null
            )
        }

        if (!spoofReport.passed) {
            val decision = registerFailureAndMaybeLockout(policy, now)
            recordAudit("VOICE_AUTH", "SPOOF_OR_REPLAY", spoofReport.reason ?: "Failed liveness/replay check.")
            return if (decision is VoiceAuthDecision.LockedOut) {
                decision
            } else {
                VoiceAuthDecision.RejectedSpoofOrReplay(spoofReport)
            }
        }

        // 4b. Strict Neural PAD check (fails closed whenever requireNeuralPad is enabled).
        if (policy.requireNeuralPad) {
            val padEngine = neuralPadEngine
            if (padEngine == null || !padEngine.isReady) {
                val reason = "Strict neural PAD is enabled, but an ABI-compatible ONNX Runtime PAD backend and verified AASIST model are not active."
                recordAudit("VOICE_AUTH", "PAD_UNAVAILABLE", reason)
                return VoiceAuthDecision.NotConfigured(
                    reason = reason,
                    modelInstalled = modelInstalled,
                    profileEnrolled = true
                )
            }
            when (val padRes = padEngine.scoreBonaFide(samples, sampleRate)) {
                is AppResult.Failure -> {
                    recordAudit("VOICE_AUTH", "PAD_UNAVAILABLE", padRes.message)
                    return VoiceAuthDecision.NotConfigured(
                        reason = padRes.message,
                        modelInstalled = modelInstalled,
                        profileEnrolled = true
                    )
                }
                is AppResult.Success -> {
                    if (!padRes.data.isBonaFide) {
                        val decision = registerFailureAndMaybeLockout(policy, now)
                        val padSpoof = spoofReport.copy(
                            passed = false,
                            livenessScore = padRes.data.bonaFideProbability,
                            reason = "Neural PAD rejected utterance as suspected spoof/replay."
                        )
                        recordAudit("VOICE_AUTH", "PAD_REJECTED", "bonaFide=${"%.3f".format(padRes.data.bonaFideProbability)}")
                        return if (decision is VoiceAuthDecision.LockedOut) decision else VoiceAuthDecision.RejectedSpoofOrReplay(padSpoof)
                    }
                }
            }
        }

        // 5. Extract speaker embedding on-device (fail closed if native engine fails).
        val embeddingResult = embeddingEngine.extractEmbedding(samples, sampleRate)
        val liveEmbedding = when (embeddingResult) {
            is AppResult.Success -> embeddingResult.data
            is AppResult.Failure -> {
                recordAudit("VOICE_AUTH", "ENGINE_ERROR", embeddingResult.message)
                return VoiceAuthDecision.NotConfigured(
                    reason = embeddingResult.message,
                    modelInstalled = modelInstalled,
                    profileEnrolled = true
                )
            }
        }

        if (liveEmbedding.size != profile.embeddingDim) {
            recordAudit("VOICE_AUTH", "DIM_MISMATCH", "Live embedding dim ${liveEmbedding.size} != profile ${profile.embeddingDim}.")
            return VoiceAuthDecision.NotConfigured(
                reason = "Voice profile dimension mismatch. Please re-enroll.",
                modelInstalled = modelInstalled,
                profileEnrolled = false
            )
        }

        // 6. Block near-duplicate embedding replay (slightly re-encoded / trimmed playback).
        val isEmbeddingReplay = recentEmbeddings.any { prev ->
            SpeakerEmbeddingUtils.cosineSimilarity(liveEmbedding, prev) >=
                VoiceQualityAndSpoofAnalyzer.DUPLICATE_EMBEDDING_REPLAY_THRESHOLD
        }
        if (isEmbeddingReplay) {
            val replayReport = spoofReport.copy(
                passed = false,
                isDuplicateReplay = true,
                reason = "Near-duplicate voice replay detected. Please speak a fresh phrase."
            )
            val decision = registerFailureAndMaybeLockout(policy, now)
            recordAudit("VOICE_AUTH", "EMBEDDING_REPLAY", replayReport.reason.orEmpty())
            return if (decision is VoiceAuthDecision.LockedOut) {
                decision
            } else {
                VoiceAuthDecision.RejectedSpoofOrReplay(replayReport)
            }
        }

        // 7. Cosine similarity comparison against encrypted owner centroid.
        val similarity = SpeakerEmbeddingUtils.cosineSimilarity(liveEmbedding, profile.centroidEmbedding)
        val threshold = policy.similarityThreshold.coerceIn(0.45f, 0.90f)

        return if (similarity >= threshold) {
            stateStore.setFailedAttempts(0)
            stateStore.setLockoutUntilMs(0L)
            rememberUtterance(waveformHash, liveEmbedding, now)
            recordAudit(
                "VOICE_AUTH",
                "VERIFIED_OWNER",
                "score=${"%.3f".format(similarity)} threshold=${"%.2f".format(threshold)}"
            )
            VoiceAuthDecision.VerifiedOwner(
                similarityScore = similarity,
                thresholdUsed = threshold,
                qualityReport = qualityReport,
                spoofReport = spoofReport
            )
        } else {
            val maybeLockout = registerFailureAndMaybeLockout(policy, now)
            val attempts = stateStore.getFailedAttempts()
            val remaining = (policy.maxFailedAttempts - attempts).coerceAtLeast(0)
            recordAudit(
                "VOICE_AUTH",
                if (maybeLockout is VoiceAuthDecision.LockedOut) "LOCKED_OUT" else "REJECTED_SPEAKER",
                "score=${"%.3f".format(similarity)} threshold=${"%.2f".format(threshold)} attempts=$attempts"
            )
            if (maybeLockout is VoiceAuthDecision.LockedOut) {
                maybeLockout
            } else {
                VoiceAuthDecision.RejectedSpeaker(
                    similarityScore = similarity,
                    thresholdUsed = threshold,
                    failedAttemptsInWindow = attempts,
                    remainingAttemptsBeforeLockout = remaining,
                    reason = "Voice did not match the enrolled owner profile."
                )
            }
        }
    }

    private fun registerFailureAndMaybeLockout(
        policy: SecurityPolicyConfig,
        nowMs: Long
    ): VoiceAuthDecision? {
        val nextAttempts = stateStore.getFailedAttempts() + 1
        stateStore.setFailedAttempts(nextAttempts)
        return if (nextAttempts >= policy.maxFailedAttempts.coerceAtLeast(1)) {
            val cooldownSec = policy.lockoutCooldownSeconds.coerceIn(15, 300)
            stateStore.setLockoutUntilMs(nowMs + cooldownSec * 1000L)
            VoiceAuthDecision.LockedOut(
                cooldownRemainingSeconds = cooldownSec.toLong(),
                failedAttempts = nextAttempts
            )
        } else {
            null
        }
    }

    private fun rememberUtterance(hash: String, embedding: FloatArray, nowMs: Long) {
        if (recentWaveformHashes.size >= MAX_REPLAY_MEMORY) recentWaveformHashes.removeFirst()
        recentWaveformHashes.addLast(hash)
        if (recentEmbeddings.size >= MAX_REPLAY_MEMORY) recentEmbeddings.removeFirst()
        recentEmbeddings.addLast(embedding.copyOf())
        replayHistoryStore?.record(ReplayCacheEntry(hash, embedding.copyOf(), nowMs), nowMs)
    }

    private fun recordAudit(eventType: String, outcome: String, detail: String) {
        RedactingLogger.i(TAG, "$eventType [$outcome] $detail")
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
        private const val TAG = "VoiceAuthManager"
        private const val MAX_REPLAY_MEMORY = 32
    }
}
