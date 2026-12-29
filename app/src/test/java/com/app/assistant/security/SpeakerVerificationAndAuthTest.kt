package com.app.assistant.security

import com.app.assistant.common.AppResult
import com.app.assistant.domain.SecurityPolicyConfig
import com.app.assistant.domain.VoiceAuthDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class SpeakerVerificationAndAuthTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // ----- SpeakerEmbeddingUtils -----

    @Test
    fun l2Normalize_producesUnitLengthVector() {
        val normVec = SpeakerEmbeddingUtils.l2Normalize(floatArrayOf(3f, 4f))
        val length = sqrt(normVec.sumOf { (it * it).toDouble() })
        assertEquals(1.0, length, 1e-5)
        assertEquals(0.6f, normVec[0], 1e-5f)
        assertEquals(0.8f, normVec[1], 1e-5f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun l2Normalize_rejectsZeroVector() {
        SpeakerEmbeddingUtils.l2Normalize(floatArrayOf(0f, 0f, 0f))
    }

    @Test
    fun cosineSimilarity_handlesIdenticalOrthogonalOppositeAndMismatch() {
        assertEquals(1f, SpeakerEmbeddingUtils.cosineSimilarity(floatArrayOf(1f, 2f), floatArrayOf(2f, 4f)), 1e-5f)
        assertEquals(0f, SpeakerEmbeddingUtils.cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)), 1e-5f)
        assertEquals(-1f, SpeakerEmbeddingUtils.cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(-1f, 0f)), 1e-5f)
        assertEquals(0f, SpeakerEmbeddingUtils.cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(1f, 0f, 0f)), 1e-5f)
    }

    @Test
    fun leaveOneOutSimilarities_identifiesOutlierSample() {
        val cluster = listOf(
            floatArrayOf(1f, 0.05f, 0f, 0f),
            floatArrayOf(0.98f, 0.1f, 0.02f, 0f),
            floatArrayOf(0.99f, -0.04f, 0.03f, 0f),
            floatArrayOf(0f, 0f, 0f, 1f) // Outlier (different speaker)
        )
        val scores = SpeakerEmbeddingUtils.leaveOneOutSimilarities(cluster)
        assertTrue(scores[0] > 0.7f)
        assertTrue(scores[3] < 0.1f)
    }

    // ----- VoiceQualityAndSpoofAnalyzer -----

    @Test
    fun qualityAnalyzer_rejectsEmptyShortQuietAndClippedAudio() {
        assertFalse(VoiceQualityAndSpoofAnalyzer.analyzeQuality(FloatArray(0)).isAcceptable)
        assertFalse(VoiceQualityAndSpoofAnalyzer.analyzeQuality(generateSpeechLikeSignal(durationMs = 600)).isAcceptable)
        assertFalse(VoiceQualityAndSpoofAnalyzer.analyzeQuality(FloatArray(16000 * 2) { 0.002f }).isAcceptable)

        // Heavily clipped square-like wave
        val clipped = FloatArray(16000 * 2) { idx -> if ((idx / 20) % 2 == 0) 1.0f else -1.0f }
        val clipReport = VoiceQualityAndSpoofAnalyzer.analyzeQuality(clipped)
        assertFalse(clipReport.isAcceptable)
        assertTrue(clipReport.clippingRatio > 0.5f)
    }

    @Test
    fun qualityAndSpoofAnalyzer_acceptsSpeechLikeSignal() {
        val speech = generateSpeechLikeSignal(durationMs = 2500, seed = 7)
        val q = VoiceQualityAndSpoofAnalyzer.analyzeQuality(speech)
        assertTrue("Expected speech-like signal to pass quality: ${q.rejectionReason}", q.isAcceptable)

        val s = VoiceQualityAndSpoofAnalyzer.analyzeSpoofAndReplay(
            samples = speech,
            sensitivity = 0.55f
        )
        assertTrue("Expected speech-like signal to pass liveness heuristics: ${s.reason}", s.passed)
        assertFalse(s.isDuplicateReplay)
    }

    @Test
    fun spoofAnalyzer_rejectsExactReplayPureToneAndWhiteNoise() {
        val speech = generateSpeechLikeSignal(durationMs = 2500, seed = 11)
        val hash = VoiceQualityAndSpoofAnalyzer.computeWaveformSha256(speech)
        val replay = VoiceQualityAndSpoofAnalyzer.analyzeSpoofAndReplay(
            samples = speech,
            recentWaveformHashes = setOf(hash),
            waveformHash = hash
        )
        assertFalse(replay.passed)
        assertTrue(replay.isDuplicateReplay)

        // Pure 440 Hz tone
        val pureTone = FloatArray(16000 * 2) { i -> (0.4 * sin(2.0 * PI * 440.0 * i / 16000.0)).toFloat() }
        val toneReport = VoiceQualityAndSpoofAnalyzer.analyzeSpoofAndReplay(pureTone)
        assertFalse(toneReport.passed)

        // Flat constant white noise
        val rng = Random(99)
        val noise = FloatArray(16000 * 2) { (rng.nextFloat() * 2f - 1f) * 0.35f }
        val noiseReport = VoiceQualityAndSpoofAnalyzer.analyzeSpoofAndReplay(noise)
        assertFalse(noiseReport.passed)
    }

    // ----- EncryptedVoiceProfileStore -----

    @Test
    fun encryptedVoiceProfileStore_roundTripsDetectsTamperAndDeletesCleanly() {
        val profileDir = tempFolder.newFolder("speaker_profiles")
        val cipher = JvmAesGcmCipher()
        var enrolledState: Boolean? = null

        val store = EncryptedVoiceProfileStore(
            profileDir = profileDir,
            cipher = cipher,
            onEnrollmentStateChanged = { enrolled, _ -> enrolledState = enrolled }
        )

        val rawCentroid = floatArrayOf(0.5f, -0.5f, 0.5f, 0.5f)
        val profile = StoredVoiceProfile(
            modelId = SpeakerModelManager.MODEL_ID,
            embeddingDim = 4,
            centroidEmbedding = rawCentroid,
            sampleCount = 6,
            enrolledAtMs = 1_700_000_000_000L,
            intraSampleSimilarityAvg = 0.88f
        )

        store.saveProfile(profile)
        assertTrue(store.hasProfile())
        assertEquals(true, enrolledState)

        val loaded = store.loadProfile()
        assertNotNull(loaded)
        assertEquals(profile.modelId, loaded!!.modelId)
        assertEquals(profile.sampleCount, loaded.sampleCount)
        assertEquals(profile.enrolledAtMs, loaded.enrolledAtMs)
        assertEquals(1f, SpeakerEmbeddingUtils.cosineSimilarity(loaded.centroidEmbedding, rawCentroid), 1e-5f)

        // Tamper with the last encrypted byte -> GCM authentication must fail closed and return null
        val encFile = profileDir.resolve(EncryptedVoiceProfileStore.PROFILE_FILE_NAME)
        val bytes = encFile.readBytes()
        bytes[bytes.lastIndex] = (bytes[bytes.lastIndex].toInt() xor 0xFF).toByte()
        encFile.writeBytes(bytes)
        assertNull(store.loadProfile())

        assertTrue(store.deleteProfile())
        assertFalse(store.hasProfile())
        assertEquals(false, enrolledState)
    }

    // ----- VoiceAuthManager -----

    @Test
    fun voiceAuthManager_failsClosedWhenModelOrProfileMissingOrMismatched() {
        val engine = FakeEmbeddingEngine(SpeakerModelManager.MODEL_ID)
        val profileStore = InMemoryProfileStore()
        val stateStore = InMemoryStateStore(SecurityPolicyConfig())
        val speech = generateSpeechLikeSignal(durationMs = 2400, seed = 1)

        val noModel = VoiceAuthManager(engine, profileStore, stateStore, isModelInstalled = { false })
        assertTrue(noModel.verifyOwnerVoice(speech) is VoiceAuthDecision.NotConfigured)

        val noProfile = VoiceAuthManager(engine, profileStore, stateStore, isModelInstalled = { true })
        assertTrue(noProfile.verifyOwnerVoice(speech) is VoiceAuthDecision.NotConfigured)

        profileStore.saveProfile(ownerProfile(modelId = "legacy_other_model"))
        assertTrue(noProfile.verifyOwnerVoice(speech) is VoiceAuthDecision.NotConfigured)
    }

    @Test
    fun voiceAuthManager_rejectsLowQualityWithoutCallingEmbeddingEngine() {
        val engine = FakeEmbeddingEngine(SpeakerModelManager.MODEL_ID)
        val profileStore = InMemoryProfileStore().apply { saveProfile(ownerProfile()) }
        val stateStore = InMemoryStateStore(SecurityPolicyConfig())
        val manager = VoiceAuthManager(engine, profileStore, stateStore, isModelInstalled = { true })

        val decision = manager.verifyOwnerVoice(generateSpeechLikeSignal(durationMs = 400))
        assertTrue(decision is VoiceAuthDecision.RejectedLowQuality)
        assertEquals(0, engine.callCount)
    }

    @Test
    fun voiceAuthManager_verifiesOwnerAndBlocksExactAndEmbeddingReplays() {
        val ownerEmb = SpeakerEmbeddingUtils.l2Normalize(floatArrayOf(1f, 0f, 0f, 0f))
        val engine = FakeEmbeddingEngine(SpeakerModelManager.MODEL_ID).apply {
            nextEmbedding = ownerEmb
        }
        val profileStore = InMemoryProfileStore().apply { saveProfile(ownerProfile(centroid = ownerEmb)) }
        val stateStore = InMemoryStateStore(SecurityPolicyConfig(similarityThreshold = 0.65f, maxFailedAttempts = 5))
        val manager = VoiceAuthManager(engine, profileStore, stateStore, isModelInstalled = { true })

        val firstSpeech = generateSpeechLikeSignal(durationMs = 2400, seed = 10)
        val ok = manager.verifyOwnerVoice(firstSpeech)
        assertTrue(ok is VoiceAuthDecision.VerifiedOwner)
        assertEquals(0, stateStore.getFailedAttempts())

        // Exact waveform replay must be rejected
        val exactReplay = manager.verifyOwnerVoice(firstSpeech)
        assertTrue(exactReplay is VoiceAuthDecision.RejectedSpoofOrReplay)
        assertTrue((exactReplay as VoiceAuthDecision.RejectedSpoofOrReplay).spoofReport.isDuplicateReplay)

        // Different waveform producing near-identical embedding (>= 0.992) must also be rejected
        val secondSpeech = generateSpeechLikeSignal(durationMs = 2400, seed = 20)
        val embReplay = manager.verifyOwnerVoice(secondSpeech)
        assertTrue(embReplay is VoiceAuthDecision.RejectedSpoofOrReplay)
        assertTrue((embReplay as VoiceAuthDecision.RejectedSpoofOrReplay).spoofReport.isDuplicateReplay)

        // Fresh live utterance with normal natural embedding variation (~0.88 cosine) succeeds
        engine.nextEmbedding = SpeakerEmbeddingUtils.l2Normalize(floatArrayOf(0.88f, 0.47f, 0f, 0f))
        val thirdSpeech = generateSpeechLikeSignal(durationMs = 2400, seed = 30)
        assertTrue(manager.verifyOwnerVoice(thirdSpeech) is VoiceAuthDecision.VerifiedOwner)
    }

    @Test
    fun voiceAuthManager_rejectsUnauthorizedSpeakerLocksOutAndRecoversAfterCooldown() {
        var nowMs = 10_000L
        val ownerEmb = SpeakerEmbeddingUtils.l2Normalize(floatArrayOf(1f, 0f, 0f, 0f))
        val imposterEmb = SpeakerEmbeddingUtils.l2Normalize(floatArrayOf(0.1f, 0.99f, 0f, 0f))

        val engine = FakeEmbeddingEngine(SpeakerModelManager.MODEL_ID).apply {
            nextEmbedding = imposterEmb
        }
        val profileStore = InMemoryProfileStore().apply { saveProfile(ownerProfile(centroid = ownerEmb)) }
        val stateStore = InMemoryStateStore(
            SecurityPolicyConfig(
                similarityThreshold = 0.65f,
                maxFailedAttempts = 2,
                lockoutCooldownSeconds = 60
            )
        )
        val manager = VoiceAuthManager(
            embeddingEngine = engine,
            profileStore = profileStore,
            stateStore = stateStore,
            isModelInstalled = { true },
            clockMs = { nowMs }
        )

        val attempt1 = manager.verifyOwnerVoice(generateSpeechLikeSignal(durationMs = 2400, seed = 101))
        assertTrue(attempt1 is VoiceAuthDecision.RejectedSpeaker)
        assertEquals(1, (attempt1 as VoiceAuthDecision.RejectedSpeaker).remainingAttemptsBeforeLockout)

        val attempt2 = manager.verifyOwnerVoice(generateSpeechLikeSignal(durationMs = 2400, seed = 102))
        assertTrue(attempt2 is VoiceAuthDecision.LockedOut)
        assertEquals(60L, (attempt2 as VoiceAuthDecision.LockedOut).cooldownRemainingSeconds)

        // Even with the real owner's voice, lockout MUST block during cooldown without calling engine
        val callsBeforeLockoutCheck = engine.callCount
        engine.nextEmbedding = ownerEmb
        nowMs += 15_000L
        val blocked = manager.verifyOwnerVoice(generateSpeechLikeSignal(durationMs = 2400, seed = 103))
        assertTrue(blocked is VoiceAuthDecision.LockedOut)
        assertEquals(45L, (blocked as VoiceAuthDecision.LockedOut).cooldownRemainingSeconds)
        assertEquals(callsBeforeLockoutCheck, engine.callCount)

        // After cooldown expires, genuine owner is verified and failed counter resets
        nowMs += 50_000L
        val recovered = manager.verifyOwnerVoice(generateSpeechLikeSignal(durationMs = 2400, seed = 104))
        assertTrue(recovered is VoiceAuthDecision.VerifiedOwner)
        assertEquals(0, stateStore.getFailedAttempts())
    }

    @Test
    fun voiceAuthManager_failsClosedWhenEmbeddingEngineErrors() {
        val engine = FakeEmbeddingEngine(SpeakerModelManager.MODEL_ID).apply {
            failMessage = "Model load failed"
        }
        val profileStore = InMemoryProfileStore().apply { saveProfile(ownerProfile()) }
        val stateStore = InMemoryStateStore(SecurityPolicyConfig())
        val manager = VoiceAuthManager(engine, profileStore, stateStore, isModelInstalled = { true })

        val decision = manager.verifyOwnerVoice(generateSpeechLikeSignal(durationMs = 2400, seed = 55))
        assertTrue(decision is VoiceAuthDecision.NotConfigured)
    }

    // ----- Helpers -----

    private fun ownerProfile(
        modelId: String = SpeakerModelManager.MODEL_ID,
        centroid: FloatArray = floatArrayOf(1f, 0f, 0f, 0f)
    ) = StoredVoiceProfile(
        modelId = modelId,
        embeddingDim = centroid.size,
        centroidEmbedding = SpeakerEmbeddingUtils.l2Normalize(centroid),
        sampleCount = 6,
        enrolledAtMs = 1_000L,
        intraSampleSimilarityAvg = 0.9f
    )

    /**
     * Synthesizes a multi-harmonic, pitch-swept, syllable-modulated signal with short natural
     * pauses and mild unvoiced consonant bursts so acoustic quality/liveness tests behave like speech.
     */
    private fun generateSpeechLikeSignal(durationMs: Int, sampleRate: Int = 16000, seed: Int = 42): FloatArray {
        val total = (durationMs.toLong() * sampleRate / 1000L).toInt()
        val out = FloatArray(total)
        val rng = Random(seed)
        var phase = 0.0
        for (i in 0 until total) {
            val t = i.toDouble() / sampleRate
            // Alternate voiced syllables (~220 ms) and brief quiet/consonant gaps (~90 ms)
            val syllablePhase = (t % 0.31) / 0.31
            val isPause = syllablePhase > 0.78
            val isFricative = syllablePhase in 0.65..0.78
            val envelope = when {
                isPause -> 0.004
                isFricative -> 0.16
                else -> 0.30 + 0.18 * sin(2.0 * PI * 3.5 * t)
            }
            val f0 = 135.0 + 35.0 * sin(2.0 * PI * 2.1 * t + seed)
            phase += 2.0 * PI * f0 / sampleRate
            // Glottal-like harmonic series (1/k rolloff up to ~2 kHz) matching natural speech formants
            var voiced = 0.0
            var weightSum = 0.0
            for (k in 1..12) {
                val w = 1.0 / k
                voiced += w * sin(k * phase)
                weightSum += w
            }
            voiced /= weightSum
            val sample = if (isFricative) {
                (rng.nextDouble() * 2.0 - 1.0) * envelope
            } else {
                voiced * envelope + (rng.nextDouble() * 2.0 - 1.0) * 0.004
            }
            out[i] = sample.toFloat().coerceIn(-0.95f, 0.95f)
        }
        return out
    }

    private class FakeEmbeddingEngine(override val modelId: String) : SpeakerEmbeddingEngine {
        override val isReady: Boolean = true
        override val embeddingDim: Int = 4
        var callCount = 0
        var nextEmbedding: FloatArray = floatArrayOf(1f, 0f, 0f, 0f)
        var failMessage: String? = null

        override fun initialize(): AppResult<Unit> = AppResult.Success(Unit)

        override fun extractEmbedding(samples: FloatArray, sampleRate: Int): AppResult<FloatArray> {
            callCount++
            failMessage?.let {
                return AppResult.Failure(AppResult.ErrorCode.VOICE_AUTH_NOT_CONFIGURED, it)
            }
            return AppResult.Success(SpeakerEmbeddingUtils.l2Normalize(nextEmbedding))
        }

        override fun release() {}
    }

    private class InMemoryProfileStore : VoiceProfileRepository {
        private var stored: StoredVoiceProfile? = null
        override fun hasProfile(): Boolean = stored != null
        override fun saveProfile(profile: StoredVoiceProfile) { stored = profile }
        override fun loadProfile(): StoredVoiceProfile? = stored
        override fun deleteProfile(): Boolean { stored = null; return true }
    }

    private class InMemoryStateStore(private var policy: SecurityPolicyConfig) : VoiceAuthStateStore {
        private var failed = 0
        private var lockoutUntil = 0L
        override fun getPolicy(): SecurityPolicyConfig = policy
        override fun getFailedAttempts(): Int = failed
        override fun setFailedAttempts(count: Int) { failed = count }
        override fun getLockoutUntilMs(): Long = lockoutUntil
        override fun setLockoutUntilMs(timestampMs: Long) { lockoutUntil = timestampMs }
    }

    private class JvmAesGcmCipher : LocalCipher {
        private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256, SecureRandom()) }.generateKey()
        override fun encrypt(plaintext: ByteArray): EncryptedBlob {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            return EncryptedBlob(iv = cipher.iv, ciphertext = cipher.doFinal(plaintext))
        }
        override fun decrypt(blob: EncryptedBlob): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob.iv))
            return cipher.doFinal(blob.ciphertext)
        }
    }
}
