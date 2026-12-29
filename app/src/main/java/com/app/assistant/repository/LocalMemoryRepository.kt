package com.app.assistant.repository

import com.app.assistant.common.RedactingLogger
import com.app.assistant.db.CommandUsageEntity
import com.app.assistant.db.EncryptionUtil
import com.app.assistant.db.MemoryDao
import com.app.assistant.db.MemoryFactEntity
import com.app.assistant.db.ReminderTaskEntity
import com.app.assistant.domain.MemoryFact
import com.app.assistant.domain.ReminderTaskItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Abstraction over string authenticated encryption so [LocalMemoryRepository] can be tested
 * on the JVM without Android Keystore internals.
 */
interface MemoryStringCipher {
    fun encrypt(plaintext: String): Pair<String, String>
    fun decrypt(ciphertext: String, iv: String): String
}

object KeystoreMemoryStringCipher : MemoryStringCipher {
    override fun encrypt(plaintext: String): Pair<String, String> =
        EncryptionUtil.encrypt(plaintext)

    override fun decrypt(ciphertext: String, iv: String): String =
        EncryptionUtil.decrypt(ciphertext, iv)
}

/**
 * Encrypted local personalization store backed by Room (`conversation.db`, excluded from backup)
 * and strict Android Keystore AES-256-GCM encryption.
 *
 * Privacy invariants:
 * - Memory values and reminder titles are encrypted at rest before hitting SQLite.
 * - Decrypted personal content is never logged.
 * - [buildSafePromptContext] shares only non-sensitive PREFERENCE entries (never CONTACT or NOTE).
 */
class LocalMemoryRepository(
    private val memoryDao: MemoryDao,
    private val cipher: MemoryStringCipher = KeystoreMemoryStringCipher,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    suspend fun listMemories(): List<MemoryFact> = withContext(Dispatchers.IO) {
        memoryDao.getAllMemories().map { entity ->
            val key = if (entity.keyIv.isNotEmpty()) cipher.decrypt(entity.key, entity.keyIv) else entity.key
            MemoryFact(
                id = entity.id,
                key = key,
                value = cipher.decrypt(entity.encryptedValue, entity.iv),
                category = entity.category,
                updatedAt = entity.updatedAt
            )
        }
    }

    suspend fun saveMemory(
        key: String,
        value: String,
        category: String = CATEGORY_PREFERENCE
    ): Long = withContext(Dispatchers.IO) {
        val cleanKey = key.trim().take(60).ifBlank { "Saved Note" }
        val cleanValue = value.trim().take(500)
        require(cleanValue.isNotEmpty()) { "Memory value cannot be empty." }
        val (encKey, keyIv) = cipher.encrypt(cleanKey)
        val (ciphertext, iv) = cipher.encrypt(cleanValue)
        val id = memoryDao.upsertMemory(
            MemoryFactEntity(
                key = encKey,
                keyIv = keyIv,
                encryptedValue = ciphertext,
                iv = iv,
                category = normalizeCategory(category),
                updatedAt = clockMs()
            )
        )
        RedactingLogger.i(TAG, "Encrypted local memory saved (category=${normalizeCategory(category)}).")
        id
    }

    suspend fun updateMemory(
        id: Long,
        key: String,
        value: String,
        category: String
    ) = withContext(Dispatchers.IO) {
        val cleanKey = key.trim().take(60).ifBlank { "Saved Note" }
        val cleanValue = value.trim().take(500)
        require(cleanValue.isNotEmpty()) { "Memory value cannot be empty." }
        val (encKey, keyIv) = cipher.encrypt(cleanKey)
        val (ciphertext, iv) = cipher.encrypt(cleanValue)
        memoryDao.upsertMemory(
            MemoryFactEntity(
                id = id,
                key = encKey,
                keyIv = keyIv,
                encryptedValue = ciphertext,
                iv = iv,
                category = normalizeCategory(category),
                updatedAt = clockMs()
            )
        )
        RedactingLogger.i(TAG, "Encrypted local memory updated (id=$id).")
    }

    suspend fun deleteMemory(id: Long) = withContext(Dispatchers.IO) {
        memoryDao.deleteMemoryById(id)
    }

    suspend fun clearAllMemories() = withContext(Dispatchers.IO) {
        memoryDao.clearAllMemories()
        RedactingLogger.i(TAG, "Cleared all local memories.")
    }

    suspend fun listReminders(): List<ReminderTaskItem> = withContext(Dispatchers.IO) {
        memoryDao.getAllReminders().map { entity ->
            val timeText = if (entity.displayTimeIv.isNotEmpty()) {
                cipher.decrypt(entity.displayTime, entity.displayTimeIv)
            } else {
                entity.displayTime
            }
            ReminderTaskItem(
                id = entity.id,
                title = cipher.decrypt(entity.encryptedTitle, entity.iv),
                triggerTimeMillis = entity.triggerTimeMillis,
                displayTime = timeText,
                isCompleted = entity.isCompleted,
                createdAt = entity.createdAt
            )
        }
    }

    suspend fun saveReminder(
        title: String,
        displayTime: String,
        triggerTimeMillis: Long? = null
    ): Long = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim().take(240).ifBlank { "Reminder" }
        val cleanTime = displayTime.trim().take(80).ifBlank { "Scheduled" }
        val (ciphertext, iv) = cipher.encrypt(cleanTitle)
        val (encTime, timeIv) = cipher.encrypt(cleanTime)
        val id = memoryDao.upsertReminder(
            ReminderTaskEntity(
                encryptedTitle = ciphertext,
                iv = iv,
                displayTime = encTime,
                displayTimeIv = timeIv,
                triggerTimeMillis = triggerTimeMillis,
                isCompleted = false,
                createdAt = clockMs()
            )
        )
        RedactingLogger.i(TAG, "Encrypted local reminder saved.")
        id
    }

    suspend fun setReminderCompleted(id: Long, completed: Boolean) = withContext(Dispatchers.IO) {
        memoryDao.setReminderCompleted(id, completed)
    }

    suspend fun deleteReminder(id: Long) = withContext(Dispatchers.IO) {
        memoryDao.deleteReminderById(id)
    }

    suspend fun clearCompletedReminders() = withContext(Dispatchers.IO) {
        memoryDao.clearCompletedReminders()
    }

    suspend fun clearAllReminders() = withContext(Dispatchers.IO) {
        memoryDao.clearAllReminders()
    }

    suspend fun recordCommandUsage(actionType: String) = withContext(Dispatchers.IO) {
        val normalized = actionType.trim().uppercase().take(40)
        if (normalized.isEmpty() || normalized == "GENERAL_CHAT") return@withContext
        val existing = memoryDao.getCommandStat(normalized)
        memoryDao.upsertCommandStat(
            CommandUsageEntity(
                commandKey = normalized,
                actionType = normalized,
                usageCount = (existing?.usageCount ?: 0) + 1,
                lastUsedAt = clockMs()
            )
        )
    }

    suspend fun getTopCommands(limit: Int = 5): List<CommandUsageEntity> = withContext(Dispatchers.IO) {
        memoryDao.getTopCommands(limit.coerceIn(1, 20))
    }

    suspend fun clearCommandStats() = withContext(Dispatchers.IO) {
        memoryDao.clearCommandStats()
    }

    companion object {
        private const val TAG = "LocalMemoryRepo"
        const val CATEGORY_PREFERENCE = "PREFERENCE"
        const val CATEGORY_CONTACT = "CONTACT"
        const val CATEGORY_NOTE = "NOTE"
        const val CATEGORY_GENERAL = "GENERAL"

        val ALLOWED_CATEGORIES = listOf(
            CATEGORY_PREFERENCE,
            CATEGORY_CONTACT,
            CATEGORY_NOTE,
            CATEGORY_GENERAL
        )

        fun normalizeCategory(raw: String): String {
            val upper = raw.trim().uppercase()
            return if (upper in ALLOWED_CATEGORIES) upper else CATEGORY_GENERAL
        }

        /**
         * Returns only concise, non-sensitive PREFERENCE items safe to attach as optional
         * personalization context (never exposes CONTACT or private NOTE records to remote LLMs).
         */
        fun buildSafePromptContext(memories: List<MemoryFact>, maxItems: Int = 5): String {
            val safe = memories
                .filter { it.category.equals(CATEGORY_PREFERENCE, ignoreCase = true) }
                .take(maxItems.coerceIn(1, 10))
            if (safe.isEmpty()) return ""
            return safe.joinToString("\n") { "- ${it.key}: ${it.value.take(120)}" }
        }
    }
}
