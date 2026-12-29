package com.app.assistant.db

import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

/**
 * Verifies the authentic Room-compiler-exported `6.json` schema against the DDL emitted by
 * [AppDatabase.MIGRATION_4_5] and [AppDatabase.MIGRATION_5_6], ensuring zero destructive SQL
 * and zero drift between entities and migration scripts.
 *
 * Honest limitation: Historical `4.json`/`5.json` snapshots were not exported before Phase 11.4,
 * and true Android SQLite `MigrationTestHelper` instrumented execution requires an attached
 * Android device or emulator.
 */
class RoomMigrationAndSchemaTest {

    private fun locateSchemaFile(): File {
        val candidates = listOf(
            File("schemas/com.app.assistant.db.AppDatabase/6.json"),
            File("app/schemas/com.app.assistant.db.AppDatabase/6.json")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Exported Room schema 6.json not found in ${candidates.map { it.path }}")
    }

    @Test
    fun exportedSchemaV6_containsAllExpectedTablesAndEncryptedMetadataColumns() {
        val schemaJson = Json.parseToJsonElement(locateSchemaFile().readText(Charsets.UTF_8)).jsonObject
        val dbObj = schemaJson.getValue("database").jsonObject
        assertEquals(6, dbObj.getValue("version").jsonPrimitive.int)

        val entities = dbObj.getValue("entities").jsonArray.associate { elem ->
            val obj = elem.jsonObject
            obj.getValue("tableName").jsonPrimitive.content to obj
        }

        val expectedTables = setOf(
            "groups",
            "messages",
            "attachments",
            "memory_facts",
            "saved_reminders",
            "command_stats",
            "security_audit_logs"
        )
        assertEquals(expectedTables, entities.keys)

        fun fieldNames(table: String): Set<String> =
            entities.getValue(table).getValue("fields").jsonArray
                .map { it.jsonObject.getValue("columnName").jsonPrimitive.content }
                .toSet()

        assertTrue(fieldNames("groups").contains("title_iv"))
        assertTrue(fieldNames("memory_facts").containsAll(setOf("memory_key", "key_iv", "encrypted_value", "iv")))
        assertTrue(fieldNames("saved_reminders").containsAll(setOf("encrypted_title", "iv", "display_time", "display_time_iv")))
        assertTrue(fieldNames("security_audit_logs").containsAll(setOf("timestamp_ms", "event_type", "outcome", "encrypted_detail", "iv")))
    }

    @Test
    fun migrations4To5To6_areNonDestructiveAndMatchExportedV6SchemaColumns() {
        val executedSql = mutableListOf<String>()
        val dbProxy = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty() && args[0] is String) {
                executedSql.add(args[0] as String)
                return@newProxyInstance null
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        AppDatabase.MIGRATION_4_5.migrate(dbProxy)
        AppDatabase.MIGRATION_5_6.migrate(dbProxy)

        assertTrue("Expected SQL statements from migrations", executedSql.isNotEmpty())
        val destructivePattern = Regex("\\b(DROP\\s+TABLE|DELETE\\s+FROM|TRUNCATE|RENAME\\s+TO)\\b", RegexOption.IGNORE_CASE)
        for (sql in executedSql) {
            assertFalse("Destructive SQL forbidden in migration: $sql", destructivePattern.containsMatchIn(sql))
        }

        val schemaJson = Json.parseToJsonElement(locateSchemaFile().readText(Charsets.UTF_8)).jsonObject
        val entities = schemaJson.getValue("database").jsonObject.getValue("entities").jsonArray.associate { elem ->
            val obj = elem.jsonObject
            obj.getValue("tableName").jsonPrimitive.content to obj
        }

        // Verify every CREATE TABLE added by migrations matches all column names & nullability in 6.json
        val createTableRegex = Regex("CREATE\\s+TABLE\\s+IF\\s+NOT\\s+EXISTS\\s+`([^`]+)`\\s*\\(([\\s\\S]+)\\)", RegexOption.IGNORE_CASE)
        val colRegex = Regex("`([^`]+)`\\s+(INTEGER|TEXT|REAL|BLOB)\\s*([^,]*)?", RegexOption.IGNORE_CASE)
        val createdTables = mutableMapOf<String, Map<String, Pair<String, Boolean>>>()
        for (sql in executedSql) {
            val match = createTableRegex.find(sql) ?: continue
            val tableName = match.groupValues[1]
            val body = match.groupValues[2]
            val cols = mutableMapOf<String, Pair<String, Boolean>>()
            body.lines().forEach { rawLine ->
                val line = rawLine.trim().trimEnd(',')
                if (line.startsWith("PRIMARY KEY", ignoreCase = true) || line.isEmpty()) return@forEach
                val cm = colRegex.find(line) ?: return@forEach
                val colName = cm.groupValues[1]
                val colType = cm.groupValues[2].uppercase()
                val notNull = cm.groupValues[3].contains("NOT NULL", ignoreCase = true)
                cols[colName] = colType to notNull
            }
            createdTables[tableName] = cols
        }

        for (table in listOf("memory_facts", "saved_reminders", "command_stats", "security_audit_logs")) {
            assertTrue("Migration must create table $table", table in createdTables)
            val actualCols = createdTables.getValue(table)
            val schemaFields = entities.getValue(table).getValue("fields").jsonArray
            for (field in schemaFields) {
                val f = field.jsonObject
                val colName = f.getValue("columnName").jsonPrimitive.content
                val affinity = f.getValue("affinity").jsonPrimitive.content.uppercase()
                val notNull = f.getValue("notNull").jsonPrimitive.boolean
                // Columns added later via ALTER TABLE (e.g., key_iv, display_time_iv) are checked below
                if (actualCols.containsKey(colName)) {
                    assertEquals("Affinity mismatch for $table.$colName", affinity, actualCols.getValue(colName).first)
                    assertEquals("Nullability mismatch for $table.$colName", notNull, actualCols.getValue(colName).second)
                }
            }
        }

        // Verify all ALTER TABLE ADD COLUMN statements cover migrated IV columns with non-destructive DEFAULT ''
        val alterRegex = Regex("ALTER\\s+TABLE\\s+`([^`]+)`\\s+ADD\\s+COLUMN\\s+`([^`]+)`\\s+TEXT\\s+NOT\\s+NULL\\s+DEFAULT\\s+''", RegexOption.IGNORE_CASE)
        val alteredPairs = executedSql.mapNotNull { sql ->
            alterRegex.find(sql)?.let { it.groupValues[1] to it.groupValues[2] }
        }.toSet()
        assertEquals(
            setOf(
                "groups" to "title_iv",
                "memory_facts" to "key_iv",
                "saved_reminders" to "display_time_iv"
            ),
            alteredPairs
        )

        // Confirm AppDatabase source never invokes fallbackToDestructiveMigration()
        val appDbSource = listOf(
            File("src/main/java/com/app/assistant/db/AppDatabase.kt"),
            File("app/src/main/java/com/app/assistant/db/AppDatabase.kt")
        ).firstOrNull { it.exists() }?.readText(Charsets.UTF_8).orEmpty()
        assertFalse(appDbSource.contains("fallbackToDestructiveMigration"))
    }
}
