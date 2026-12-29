package com.app.assistant.security

import android.content.Context
import com.app.assistant.common.RedactingLogger
import com.app.assistant.db.AppDatabase
import com.app.assistant.db.EncryptionUtil
import com.app.assistant.db.SecurityAuditEntity
import com.app.assistant.domain.SecurityAuditEntry
import com.app.assistant.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * Bounded, redacted, AES-256-GCM persistent security audit log backed by Room (`security_audit_logs`).
 * Never stores spoken transcripts, raw audio, embeddings, phone numbers, or API credentials.
 */
class SecurityAuditLog(
    private val maxEntries: Int = 100,
    private val appContext: Context? = null
) {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _entries = MutableStateFlow<List<SecurityAuditEntry>>(emptyList())
    val entries: StateFlow<List<SecurityAuditEntry>> = _entries.asStateFlow()

    @Volatile
    private var loadedFromDisk = false

    fun loadPersistedAsync() {
        val ctx = appContext ?: return
        if (loadedFromDisk) return
        loadedFromDisk = true
        ioScope.launch {
            try {
                val dao = AppDatabase.getDatabase(ctx).memoryDao()
                val loaded = dao.getRecentAuditLogs(maxEntries).map { entity ->
                    SecurityAuditEntry(
                        id = entity.id,
                        timestampMillis = entity.timestampMillis,
                        eventType = entity.eventType,
                        outcome = entity.outcome,
                        detail = EncryptionUtil.decrypt(entity.encryptedDetail, entity.iv)
                    )
                }
                _entries.value = loaded
            } catch (e: Exception) {
                RedactingLogger.e("SecurityAuditLog", "Failed to load persisted audit logs.", e)
            }
        }
    }

    fun append(entry: SecurityAuditEntry) {
        val safeDetail = RedactingLogger.redact(entry.detail).take(240)
        val safeEntry = entry.copy(detail = safeDetail)
        _entries.update { current ->
            (listOf(safeEntry) + current).take(maxEntries)
        }
        val ctx = appContext ?: return
        ioScope.launch {
            try {
                val (encDetail, iv) = EncryptionUtil.encrypt(safeDetail)
                val dao = AppDatabase.getDatabase(ctx).memoryDao()
                dao.insertAuditLog(
                    SecurityAuditEntity(
                        timestampMillis = safeEntry.timestampMillis,
                        eventType = safeEntry.eventType,
                        outcome = safeEntry.outcome,
                        encryptedDetail = encDetail,
                        iv = iv
                    )
                )
                dao.pruneAuditLogs(maxEntries)
            } catch (e: Exception) {
                RedactingLogger.e("SecurityAuditLog", "Failed to persist encrypted audit entry.", e)
            }
        }
    }

    fun clear() {
        _entries.value = emptyList()
        val ctx = appContext ?: return
        ioScope.launch {
            try {
                AppDatabase.getDatabase(ctx).memoryDao().clearAuditLogs()
            } catch (e: Exception) {
                RedactingLogger.e("SecurityAuditLog", "Failed to clear persisted audit logs.", e)
            }
        }
    }
}

/**
 * App-scoped unified security runtime sharing one speaker model manager, PAD engine slot,
 * persistent encrypted replay cache, profile store, biometric/credential authenticator,
 * action-bound authorization engine, and persistent encrypted audit log.
 */
class SecurityRuntime private constructor(context: Context) {

    private val appContext = context.applicationContext
    val settingsRepository = SettingsRepository.getInstance(appContext)
    val auditLog = SecurityAuditLog(maxEntries = 100, appContext = appContext).also {
        it.loadPersistedAsync()
    }

    val speakerModelManager = SpeakerModelManager(appContext)
    val embeddingEngine = SherpaSpeakerEmbeddingEngine(speakerModelManager)
    val padModelManager = AasistPadModelManager(appContext)
    val neuralPadEngine = RuntimeAasistPadEngine(padModelManager)

    private val profileDir = File(appContext.filesDir, EncryptedVoiceProfileStore.PROFILE_DIR_NAME)
    val profileStore = EncryptedVoiceProfileStore(settingsRepository)
    val replayHistoryStore = EncryptedReplayHistoryStore(profileDir)
    val authStateStore = SettingsVoiceAuthStateStore(settingsRepository)
    val biometricAuthManager = AndroidBiometricAuthManager(appContext)

    val voiceAuthManager = VoiceAuthManager(
        embeddingEngine = embeddingEngine,
        profileStore = profileStore,
        stateStore = authStateStore,
        isModelInstalled = { speakerModelManager.isModelDownloaded() },
        replayHistoryStore = replayHistoryStore,
        neuralPadEngine = neuralPadEngine,
        onAuditEvent = { entry -> auditLog.append(entry) }
    )

    val authorizationEngine = ActionAuthorizationEngine(
        policyProvider = { settingsRepository.getSecurityPolicy() },
        isVoiceAuthConfigured = {
            speakerModelManager.isModelDownloaded() &&
                profileStore.hasProfile() &&
                settingsRepository.isVoiceProfileEnrolled()
        },
        getLockoutRemainingSeconds = { voiceAuthManager.getRemainingLockoutSeconds() },
        onAuditEvent = { entry -> auditLog.append(entry) }
    )

    fun wipeVoiceProfile(): Boolean {
        val deleted = profileStore.deleteProfile()
        voiceAuthManager.clearReplayHistory()
        authorizationEngine.revokeAllGrants("Owner voice profile deleted.")
        auditLog.append(
            SecurityAuditEntry(
                id = System.currentTimeMillis(),
                timestampMillis = System.currentTimeMillis(),
                eventType = "PROFILE",
                outcome = if (deleted) "WIPED" else "WIPE_ERROR",
                detail = "Encrypted owner voice template and replay cache wiped."
            )
        )
        return deleted
    }

    companion object {
        @Volatile
        private var instance: SecurityRuntime? = null

        fun getInstance(context: Context): SecurityRuntime {
            return instance ?: synchronized(this) {
                instance ?: SecurityRuntime(context).also { instance = it }
            }
        }
    }
}
