package com.app.assistant.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Encrypted local memory fact stored in Room (value encrypted via Android Keystore AES-256-GCM).
 */
@Entity(tableName = "memory_facts")
data class MemoryFactEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,

    @ColumnInfo(name = "memory_key")
    val key: String,

    @ColumnInfo(name = "key_iv", defaultValue = "")
    val keyIv: String = "",

    @ColumnInfo(name = "encrypted_value")
    val encryptedValue: String,

    @ColumnInfo(name = "iv")
    val iv: String,

    @ColumnInfo(name = "category")
    val category: String,

    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

/**
 * Encrypted local reminder/task item stored in Room.
 */
@Entity(tableName = "saved_reminders")
data class ReminderTaskEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,

    @ColumnInfo(name = "encrypted_title")
    val encryptedTitle: String,

    @ColumnInfo(name = "iv")
    val iv: String,

    @ColumnInfo(name = "display_time")
    val displayTime: String,

    @ColumnInfo(name = "display_time_iv", defaultValue = "")
    val displayTimeIv: String = "",

    @ColumnInfo(name = "trigger_time_ms")
    val triggerTimeMillis: Long?,

    @ColumnInfo(name = "is_completed")
    val isCompleted: Boolean,

    @ColumnInfo(name = "created_at")
    val createdAt: Long
)

/**
 * Privacy-safe aggregate usage counter for frequent assistant commands.
 * Stores only the allowlisted action type — never raw transcripts or contact details.
 */
@Entity(tableName = "command_stats")
data class CommandUsageEntity(
    @PrimaryKey
    @ColumnInfo(name = "command_key")
    val commandKey: String,

    @ColumnInfo(name = "action_type")
    val actionType: String,

    @ColumnInfo(name = "usage_count")
    val usageCount: Int,

    @ColumnInfo(name = "last_used_at")
    val lastUsedAt: Long
)

/**
 * Persistent encrypted security audit event stored in Room (`conversation.db`, excluded from backup).
 * Detail text is AES-256-GCM encrypted and redacted before insertion.
 */
@Entity(tableName = "security_audit_logs")
data class SecurityAuditEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,

    @ColumnInfo(name = "timestamp_ms")
    val timestampMillis: Long,

    @ColumnInfo(name = "event_type")
    val eventType: String,

    @ColumnInfo(name = "outcome")
    val outcome: String,

    @ColumnInfo(name = "encrypted_detail")
    val encryptedDetail: String,

    @ColumnInfo(name = "iv")
    val iv: String
)
