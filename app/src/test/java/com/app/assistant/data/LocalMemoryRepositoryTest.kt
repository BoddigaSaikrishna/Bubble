package com.app.assistant.data

import com.app.assistant.db.CommandUsageEntity
import com.app.assistant.db.MemoryDao
import com.app.assistant.db.MemoryFactEntity
import com.app.assistant.db.ReminderTaskEntity
import com.app.assistant.db.SecurityAuditEntity
import com.app.assistant.repository.LocalMemoryRepository
import com.app.assistant.repository.MemoryStringCipher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

class LocalMemoryRepositoryTest {

    @Test
    fun saveUpdateDeleteMemory_encryptsAtRestAndManagesLifecycle() = runTest {
        val dao = FakeMemoryDao()
        val repo = LocalMemoryRepository(dao, JvmMemoryAesCipher())

        val id = repo.saveMemory("Theme", "Prefers dark navy UI", LocalMemoryRepository.CATEGORY_PREFERENCE)
        val rawStored = dao.memories.first { it.id == id }
        assertNotEquals("Theme", rawStored.key)
        assertTrue(rawStored.keyIv.isNotBlank())
        assertNotEquals("Prefers dark navy UI", rawStored.encryptedValue)
        assertTrue(rawStored.iv.isNotBlank())

        val loaded = repo.listMemories()
        assertEquals(1, loaded.size)
        assertEquals("Theme", loaded[0].key)
        assertEquals("Prefers dark navy UI", loaded[0].value)

        repo.updateMemory(id, "Theme", "Prefers electric blue accents", LocalMemoryRepository.CATEGORY_NOTE)
        val updated = repo.listMemories().single()
        assertEquals("Prefers electric blue accents", updated.value)
        assertEquals(LocalMemoryRepository.CATEGORY_NOTE, updated.category)

        repo.deleteMemory(id)
        assertTrue(repo.listMemories().isEmpty())

        repo.saveMemory("A", "Val A", LocalMemoryRepository.CATEGORY_GENERAL)
        repo.saveMemory("B", "Val B", LocalMemoryRepository.CATEGORY_GENERAL)
        repo.clearAllMemories()
        assertTrue(repo.listMemories().isEmpty())
    }

    @Test
    fun buildSafePromptContext_excludesContactAndNoteEntriesAndCapsCount() = runTest {
        val dao = FakeMemoryDao()
        val repo = LocalMemoryRepository(dao, JvmMemoryAesCipher())

        repo.saveMemory("Preferred Contact", "Leela +919876543210", LocalMemoryRepository.CATEGORY_CONTACT)
        repo.saveMemory("Private Note", "Bank pin reminder", LocalMemoryRepository.CATEGORY_NOTE)
        repeat(7) { i ->
            repo.saveMemory("Pref $i", "Value $i", LocalMemoryRepository.CATEGORY_PREFERENCE)
        }

        val ctx = LocalMemoryRepository.buildSafePromptContext(repo.listMemories(), maxItems = 5)
        assertFalse(ctx.contains("Leela"))
        assertFalse(ctx.contains("Bank pin"))
        assertEquals(5, ctx.lines().size)
    }

    @Test
    fun remindersAndCommandStats_crudAndRankingWork() = runTest {
        val dao = FakeMemoryDao()
        val repo = LocalMemoryRepository(dao, JvmMemoryAesCipher())

        val r1 = repo.saveReminder("Study Kotlin coroutines", "8:00 PM")
        val r2 = repo.saveReminder("Call Mom", "9:00 PM")
        val rawReminder = dao.reminders.first { it.id == r1 }
        assertNotEquals("Study Kotlin coroutines", rawReminder.encryptedTitle)
        assertNotEquals("8:00 PM", rawReminder.displayTime)
        assertTrue(rawReminder.displayTimeIv.isNotBlank())

        repo.setReminderCompleted(r1, true)
        val listAfterToggle = repo.listReminders()
        assertTrue(listAfterToggle.first { it.id == r1 }.isCompleted)
        assertFalse(listAfterToggle.first { it.id == r2 }.isCompleted)

        repo.clearCompletedReminders()
        assertEquals(1, repo.listReminders().size)
        assertEquals("Call Mom", repo.listReminders().single().title)

        repo.recordCommandUsage("CALL")
        repo.recordCommandUsage("SET_ALARM")
        repo.recordCommandUsage("SET_ALARM")
        repo.recordCommandUsage("GENERAL_CHAT") // ignored
        val top = repo.getTopCommands(limit = 5)
        assertEquals(2, top.size)
        assertEquals("SET_ALARM", top[0].actionType)
        assertEquals(2, top[0].usageCount)
        assertEquals("CALL", top[1].actionType)

        repo.clearCommandStats()
        assertTrue(repo.getTopCommands().isEmpty())
    }

    @Test
    fun legacyPreV6RowsWithEmptyKeyOrTimeIv_remainReadableAfterMigration() = runTest {
        val dao = FakeMemoryDao()
        val cipher = JvmMemoryAesCipher()
        val repo = LocalMemoryRepository(dao, cipher)

        val (encVal, valIv) = cipher.encrypt("Legacy preference value")
        dao.memories.add(
            MemoryFactEntity(
                id = 99L,
                key = "LegacyKey",
                keyIv = "", // simulates pre-v6 plaintext key migrated with DEFAULT ''
                encryptedValue = encVal,
                iv = valIv,
                category = LocalMemoryRepository.CATEGORY_PREFERENCE,
                updatedAt = 100L
            )
        )
        val (encTitle, titleIv) = cipher.encrypt("Legacy reminder")
        dao.reminders.add(
            ReminderTaskEntity(
                id = 77L,
                encryptedTitle = encTitle,
                iv = titleIv,
                displayTime = "6:30 AM",
                displayTimeIv = "", // simulates pre-v6 plaintext display_time
                triggerTimeMillis = null,
                isCompleted = false,
                createdAt = 100L
            )
        )

        assertEquals("LegacyKey", repo.listMemories().single().key)
        assertEquals("6:30 AM", repo.listReminders().single().displayTime)
    }

    private class FakeMemoryDao : MemoryDao {
        val memories = mutableListOf<MemoryFactEntity>()
        val reminders = mutableListOf<ReminderTaskEntity>()
        private val stats = mutableMapOf<String, CommandUsageEntity>()
        private var nextMemId = 1L
        private var nextRemId = 1L

        override suspend fun getAllMemories(): List<MemoryFactEntity> =
            memories.sortedByDescending { it.updatedAt }

        override suspend fun upsertMemory(entity: MemoryFactEntity): Long {
            val id = if (entity.id == 0L) nextMemId++ else entity.id
            memories.removeAll { it.id == id }
            memories.add(entity.copy(id = id))
            return id
        }

        override suspend fun deleteMemoryById(id: Long) { memories.removeAll { it.id == id } }
        override suspend fun clearAllMemories() { memories.clear() }

        override suspend fun getAllReminders(): List<ReminderTaskEntity> =
            reminders.sortedWith(compareBy<ReminderTaskEntity> { it.isCompleted }.thenByDescending { it.createdAt })

        override suspend fun upsertReminder(entity: ReminderTaskEntity): Long {
            val id = if (entity.id == 0L) nextRemId++ else entity.id
            reminders.removeAll { it.id == id }
            reminders.add(entity.copy(id = id))
            return id
        }

        override suspend fun setReminderCompleted(id: Long, completed: Boolean) {
            val idx = reminders.indexOfFirst { it.id == id }
            if (idx >= 0) reminders[idx] = reminders[idx].copy(isCompleted = completed)
        }

        override suspend fun deleteReminderById(id: Long) { reminders.removeAll { it.id == id } }
        override suspend fun clearCompletedReminders() { reminders.removeAll { it.isCompleted } }
        override suspend fun clearAllReminders() { reminders.clear() }

        override suspend fun getTopCommands(limit: Int): List<CommandUsageEntity> =
            stats.values.sortedWith(compareByDescending<CommandUsageEntity> { it.usageCount }.thenByDescending { it.lastUsedAt }).take(limit)

        override suspend fun getCommandStat(commandKey: String): CommandUsageEntity? = stats[commandKey]
        override suspend fun upsertCommandStat(entity: CommandUsageEntity) { stats[entity.commandKey] = entity }
        override suspend fun clearCommandStats() { stats.clear() }

        private val audits = mutableListOf<SecurityAuditEntity>()
        private var nextAuditId = 1L
        override suspend fun getRecentAuditLogs(limit: Int): List<SecurityAuditEntity> =
            audits.sortedWith(compareByDescending<SecurityAuditEntity> { it.timestampMillis }.thenByDescending { it.id }).take(limit)
        override suspend fun insertAuditLog(entity: SecurityAuditEntity): Long {
            val id = if (entity.id == 0L) nextAuditId++ else entity.id
            audits.add(entity.copy(id = id))
            return id
        }
        override suspend fun pruneAuditLogs(keep: Int) {
            val keepIds = getRecentAuditLogs(keep).map { it.id }.toSet()
            audits.removeAll { it.id !in keepIds }
        }
        override suspend fun clearAuditLogs() { audits.clear() }
    }

    private class JvmMemoryAesCipher : MemoryStringCipher {
        private val key = KeyGenerator.getInstance("AES").apply { init(256, SecureRandom()) }.generateKey()
        override fun encrypt(plaintext: String): Pair<String, String> {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val ct = Base64.getEncoder().encodeToString(cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8)))
            val iv = Base64.getEncoder().encodeToString(cipher.iv)
            return ct to iv
        }
        override fun decrypt(ciphertext: String, iv: String): String {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, Base64.getDecoder().decode(iv)))
            return String(cipher.doFinal(Base64.getDecoder().decode(ciphertext)), Charsets.UTF_8)
        }
    }
}
