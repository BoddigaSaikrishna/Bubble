package com.app.assistant.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        GroupEntity::class,
        MessageEntity::class,
        AttachmentEntity::class,
        MemoryFactEntity::class,
        ReminderTaskEntity::class,
        CommandUsageEntity::class,
        SecurityAuditEntity::class
    ],
    version = 6,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun memoryDao(): MemoryDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `memory_facts` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `memory_key` TEXT NOT NULL,
                        `encrypted_value` TEXT NOT NULL,
                        `iv` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `updated_at` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `saved_reminders` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `encrypted_title` TEXT NOT NULL,
                        `iv` TEXT NOT NULL,
                        `display_time` TEXT NOT NULL,
                        `trigger_time_ms` INTEGER,
                        `is_completed` INTEGER NOT NULL,
                        `created_at` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `command_stats` (
                        `command_key` TEXT NOT NULL,
                        `action_type` TEXT NOT NULL,
                        `usage_count` INTEGER NOT NULL,
                        `last_used_at` INTEGER NOT NULL,
                        PRIMARY KEY(`command_key`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `groups` ADD COLUMN `title_iv` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `memory_facts` ADD COLUMN `key_iv` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `saved_reminders` ADD COLUMN `display_time_iv` TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `security_audit_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `timestamp_ms` INTEGER NOT NULL,
                        `event_type` TEXT NOT NULL,
                        `outcome` TEXT NOT NULL,
                        `encrypted_detail` TEXT NOT NULL,
                        `iv` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "conversation.db"
                )
                    .addMigrations(MIGRATION_4_5, MIGRATION_5_6)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
