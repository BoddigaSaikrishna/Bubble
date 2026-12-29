package com.app.assistant.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface MemoryDao {
    // ---- Memory Facts ----
    @Query("SELECT * FROM memory_facts ORDER BY updated_at DESC")
    suspend fun getAllMemories(): List<MemoryFactEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMemory(entity: MemoryFactEntity): Long

    @Query("DELETE FROM memory_facts WHERE id = :id")
    suspend fun deleteMemoryById(id: Long)

    @Query("DELETE FROM memory_facts")
    suspend fun clearAllMemories()

    // ---- Saved Reminders / Tasks ----
    @Query("SELECT * FROM saved_reminders ORDER BY is_completed ASC, created_at DESC")
    suspend fun getAllReminders(): List<ReminderTaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReminder(entity: ReminderTaskEntity): Long

    @Query("UPDATE saved_reminders SET is_completed = :completed WHERE id = :id")
    suspend fun setReminderCompleted(id: Long, completed: Boolean)

    @Query("DELETE FROM saved_reminders WHERE id = :id")
    suspend fun deleteReminderById(id: Long)

    @Query("DELETE FROM saved_reminders WHERE is_completed = 1")
    suspend fun clearCompletedReminders()

    @Query("DELETE FROM saved_reminders")
    suspend fun clearAllReminders()

    // ---- Command Usage Stats ----
    @Query("SELECT * FROM command_stats ORDER BY usage_count DESC, last_used_at DESC LIMIT :limit")
    suspend fun getTopCommands(limit: Int): List<CommandUsageEntity>

    @Query("SELECT * FROM command_stats WHERE command_key = :commandKey LIMIT 1")
    suspend fun getCommandStat(commandKey: String): CommandUsageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCommandStat(entity: CommandUsageEntity)

    @Query("DELETE FROM command_stats")
    suspend fun clearCommandStats()

    // ---- Persistent Encrypted Security Audit Logs ----
    @Query("SELECT * FROM security_audit_logs ORDER BY timestamp_ms DESC, id DESC LIMIT :limit")
    suspend fun getRecentAuditLogs(limit: Int): List<SecurityAuditEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAuditLog(entity: SecurityAuditEntity): Long

    @Query("DELETE FROM security_audit_logs WHERE id NOT IN (SELECT id FROM security_audit_logs ORDER BY timestamp_ms DESC, id DESC LIMIT :keep)")
    suspend fun pruneAuditLogs(keep: Int)

    @Query("DELETE FROM security_audit_logs")
    suspend fun clearAuditLogs()
}
