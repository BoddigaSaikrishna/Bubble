package com.app.assistant.security

import android.content.Context
import com.app.assistant.common.RedactingLogger
import com.app.assistant.db.AppDatabase
import com.app.assistant.integrations.NotificationSummaryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * One-tap secure wipe of all local BUBBLY data:
 * - Encrypted Room DB tables (`groups`, `messages`, `attachments`, `memory_facts`, `saved_reminders`, `command_stats`, `security_audit_logs`)
 * - Encrypted attachment files
 * - Owner voice profile + persistent replay cache + active authorization grants
 * - Volatile notification summary buffer
 * - EncryptedSharedPreferences (`secure_prefs.xml`) & `app_prefs.xml`
 * - Optional downloaded ML models (wake-word, speaker, PAD, STT, TTS)
 */
object LocalDataWiper {
    private const val TAG = "LocalDataWiper"

    suspend fun wipeAll(
        context: Context,
        includeDownloadedModels: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        var success = true
        val appContext = context.applicationContext
        val runtime = SecurityRuntime.getInstance(appContext)

        // 1. Revoke grants, wipe voice profile, replay cache, and notification buffer
        try {
            runtime.authorizationEngine.revokeAllGrants("Full local data wipe.")
            runtime.wipeVoiceProfile()
            runtime.auditLog.clear()
            NotificationSummaryStore.clear()
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Error wiping security runtime state.", e)
            success = false
        }

        // 2. Wipe Room DB tables completely
        try {
            AppDatabase.getDatabase(appContext).clearAllTables()
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Error clearing Room database tables.", e)
            success = false
        }

        // 3. Wipe encrypted attachment files
        try {
            val attDir = File(appContext.filesDir, "attachments")
            if (attDir.exists()) attDir.deleteRecursively()
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Error deleting encrypted attachments.", e)
            success = false
        }

        // 4. Optional: wipe downloaded ML models
        if (includeDownloadedModels) {
            listOf("sherpa-onnx", "sherpa-onnx-kws", "sherpa-onnx-tts", "speaker_models", "pad_models").forEach { dirName ->
                try {
                    val dir = File(appContext.filesDir, dirName)
                    if (dir.exists()) dir.deleteRecursively()
                } catch (e: Exception) {
                    RedactingLogger.e(TAG, "Error deleting model dir $dirName", e)
                    success = false
                }
            }
        }

        // 5. Clear preferences (API keys, security settings, app prefs) in memory and on disk
        try {
            runtime.settingsRepository.clearAllSecurePreferences()
            appContext.getSharedPreferences("app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
            // Remove leftover preference XML files so Keystore-encrypted API keys and metadata are gone
            listOf("secure_prefs.xml", "bubbly_security_prefs.xml", "app_prefs.xml").forEach { fileName ->
                val prefFile = File(appContext.applicationInfo.dataDir, "shared_prefs/$fileName")
                if (prefFile.exists()) prefFile.delete()
            }
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Error clearing preferences.", e)
            success = false
        }

        RedactingLogger.i(TAG, "Completed full local data wipe (includeModels=$includeDownloadedModels, ok=$success).")
        success
    }
}
