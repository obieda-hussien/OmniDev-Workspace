package com.omnidev.workspace.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.omnidev.workspace.data.db.dao.BuildDiagnosticDao
import com.omnidev.workspace.data.db.dao.ChatMessageDao
import com.omnidev.workspace.data.db.dao.ChatSessionDao
import com.omnidev.workspace.data.db.dao.EpisodicMemoryDao
import com.omnidev.workspace.data.db.dao.KnowledgeDao
import com.omnidev.workspace.data.db.dao.ReflexionDao
import com.omnidev.workspace.data.db.dao.RepoIndexDao
import com.omnidev.workspace.data.db.dao.RollbackDao
import com.omnidev.workspace.data.db.dao.SystemKnowledgeDao
import com.omnidev.workspace.data.db.dao.TaskStateDao
import com.omnidev.workspace.data.db.dao.ToolExecutionDao
import com.omnidev.workspace.data.db.dao.ScheduledTaskDao
import com.omnidev.workspace.data.db.dao.SharedMemoryDao
import com.omnidev.workspace.data.db.entities.AgentTaskEntity
import com.omnidev.workspace.data.db.entities.BuildDiagnosticEntry
import com.omnidev.workspace.data.db.entities.ChatMessageEntity
import com.omnidev.workspace.data.db.entities.ChatSessionEntity
import com.omnidev.workspace.data.db.entities.EpisodicMemoryEntry
import com.omnidev.workspace.data.db.entities.KnowledgeSnippet
import com.omnidev.workspace.data.db.entities.ReflexionLessonEntry
import com.omnidev.workspace.data.db.entities.RepoFileIndexEntry
import com.omnidev.workspace.data.db.entities.RepoSymbolEntry
import com.omnidev.workspace.data.db.entities.RollbackSnapshotEntry
import com.omnidev.workspace.data.db.entities.SystemKnowledgeEntry
import com.omnidev.workspace.data.db.entities.ToolExecutionEntry
import com.omnidev.workspace.data.db.entities.ScheduledTaskEntity
import com.omnidev.workspace.data.db.entities.SharedMemoryRecordEntity
import com.omnidev.workspace.data.db.entities.TaskCycleEntity
import com.omnidev.workspace.data.db.entities.TaskEventEntity
import com.omnidev.workspace.data.db.entities.TaskInvocationEntity
import com.omnidev.workspace.data.db.entities.TaskPlanEntity
import com.omnidev.workspace.data.db.entities.TaskStepEntity

/**
 * Single Room database instance for all persisted OmniDev data:
 * - Knowledge snippets (long-term memory)
 * - Chat sessions and their message history
 * - Tool execution log (agent brain memory — ADDED v7)
 * - System knowledge base (environment awareness — ADDED v7)
 *
 * Version history:
 *  1 → initial schema
 *  2 → added `isPinned` column to `chat_sessions`
 *  3 → added `source` and `telegramChatId` columns to `chat_sessions`
 *  4 → added `discordChannelId` column to `chat_sessions`
 *  5 → added `whatsappJid` column to `chat_sessions`
 *  6 → added `consoleEntriesJson` column to `chat_messages`
 *  7 → added `tool_execution_log` and `system_knowledge` tables (Agent Brain)
 *  8 → normalize `tool_execution_log` and `system_knowledge` schemas to match Room entity metadata
 *  9 → added `messageId` and `replyToMessageId` columns to `chat_messages` for threaded replies
 *  10 → added v10 entities
 *  11 → added token usage and cost metrics to `chat_messages`
 *  16 → added external-app conversation identity + per-message source context
 *  21 → added derived chat-history titles, topics and service tags
 *  22 → durable Auto model affinity scoped to conversations and workers
 *  23 → knowledge snippet temporal validity (history kept, current fact resolved)
 *  24 → knowledge snippet provenance (source type + reference)
 *  25 → keep chat run status separate from the conversation title
 */
@Database(
    entities = [
        KnowledgeSnippet::class,
        ChatSessionEntity::class,
        com.omnidev.workspace.data.db.entities.ChatHistoryMetadataEntity::class,
        ChatMessageEntity::class,
        ToolExecutionEntry::class,
        SystemKnowledgeEntry::class,
        // ── Agent Brain 2.0 (v10) ─────────────────────────
        ReflexionLessonEntry::class,
        EpisodicMemoryEntry::class,
        // ── Action Insurance / Rollback (v10) ─────────────
        RollbackSnapshotEntry::class,
        // ── Live Repository Context Engine (v10) ──────────
        RepoFileIndexEntry::class,
        RepoSymbolEntry::class,
        // ── Build Doctor Pro (v10) ────────────────────────
        BuildDiagnosticEntry::class
    , ScheduledTaskEntity::class,
        SharedMemoryRecordEntity::class,
        // ── Persistent task state (v18) ───────────────────
        AgentTaskEntity::class,
        TaskPlanEntity::class,
        TaskStepEntity::class,
        TaskCycleEntity::class,
        TaskInvocationEntity::class,
        TaskEventEntity::class,
        com.omnidev.workspace.data.db.entities.TeamRunEntity::class,
        com.omnidev.workspace.data.db.entities.AutoModelPinEntity::class],
    version = 25,
    exportSchema = false
)
abstract class OmniDevDatabase : RoomDatabase() {

    abstract fun knowledgeDao(): KnowledgeDao
    abstract fun taskStateDao(): TaskStateDao
    abstract fun teamStateDao(): com.omnidev.workspace.data.db.dao.TeamStateDao
    abstract fun chatSessionDao(): ChatSessionDao
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun toolExecutionDao(): ToolExecutionDao
    abstract fun scheduledTaskDao(): ScheduledTaskDao
    abstract fun systemKnowledgeDao(): SystemKnowledgeDao
    abstract fun reflexionDao(): ReflexionDao
    abstract fun episodicMemoryDao(): EpisodicMemoryDao
    abstract fun rollbackDao(): RollbackDao
    abstract fun repoIndexDao(): RepoIndexDao
    abstract fun buildDiagnosticDao(): BuildDiagnosticDao
    abstract fun sharedMemoryDao(): SharedMemoryDao

    companion object {
        @Volatile private var INSTANCE: OmniDevDatabase? = null

        /** Migration from v1 (no isPinned) → v2 (isPinned column added). */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE chat_sessions ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        /** Migration from v2 → v3 (source + telegramChatId columns added). */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_sessions ADD COLUMN source TEXT NOT NULL DEFAULT 'app'")
                db.execSQL("ALTER TABLE chat_sessions ADD COLUMN telegramChatId INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Migration from v3 → v4 (discordChannelId column added). */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_sessions ADD COLUMN discordChannelId TEXT NOT NULL DEFAULT ''")
            }
        }

        /** Migration from v4 → v5 (whatsappJid column added). */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_sessions ADD COLUMN whatsappJid TEXT NOT NULL DEFAULT ''")
            }
        }

        /** Migration from v5 → v6 (consoleEntriesJson column added to chat_messages). */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN consoleEntriesJson TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * Migration from v6 → v7:
         * - Adds `tool_execution_log` table for permanent agent memory
         * - Adds `system_knowledge` table for environment & tool awareness
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Tool-execution log table.
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS tool_execution_log (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        toolName TEXT NOT NULL,
                        parametersJson TEXT NOT NULL DEFAULT '{}',
                        resultSummary TEXT NOT NULL DEFAULT '',
                        success INTEGER NOT NULL,
                        executionTimeMs INTEGER NOT NULL,
                        resultSize INTEGER NOT NULL DEFAULT 0,
                        agentContext TEXT NOT NULL DEFAULT '',
                        previousToolName TEXT NOT NULL DEFAULT '',
                        sessionId TEXT NOT NULL DEFAULT '',
                        agentMode TEXT NOT NULL DEFAULT '',
                        errorMessage TEXT NOT NULL DEFAULT '',
                        resultQuality REAL NOT NULL DEFAULT 0.5,
                        hourOfDay INTEGER NOT NULL DEFAULT 0,
                        dayOfWeek INTEGER NOT NULL DEFAULT 1,
                        learningNote TEXT NOT NULL DEFAULT '',
                        flaggedForReview INTEGER NOT NULL DEFAULT 0,
                        timestamp INTEGER NOT NULL
                    )
                """.trimIndent())

                // Index tool and session lookups.
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tool_log_tool ON tool_execution_log(toolName)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tool_log_session ON tool_execution_log(sessionId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tool_log_time ON tool_execution_log(timestamp)")

                // System-knowledge table.
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS system_knowledge (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        knowledgeType TEXT NOT NULL,
                        subject TEXT NOT NULL,
                        content TEXT NOT NULL,
                        confidence REAL NOT NULL DEFAULT 1.0,
                        verificationCount INTEGER NOT NULL DEFAULT 1,
                        isValid INTEGER NOT NULL DEFAULT 1,
                        source TEXT NOT NULL DEFAULT 'agent_discovery',
                        searchTags TEXT NOT NULL DEFAULT '',
                        injectionPriority INTEGER NOT NULL DEFAULT 5,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )
                """.trimIndent())

                // Search index.
                db.execSQL("CREATE INDEX IF NOT EXISTS index_sys_knowledge_type ON system_knowledge(knowledgeType)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_sys_knowledge_subject ON system_knowledge(subject)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_sys_knowledge_priority ON system_knowledge(injectionPriority)")
            }
        }

        /**
         * Migration from v7 → v8:
         * Rebuilds `tool_execution_log` to a canonical schema so databases created from older
         * entity metadata (without defaults/indices) and migrated databases are both valid.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS index_tool_log_tool")
                db.execSQL("DROP INDEX IF EXISTS index_tool_log_session")
                db.execSQL("DROP INDEX IF EXISTS index_tool_log_time")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS tool_execution_log_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        toolName TEXT NOT NULL,
                        parametersJson TEXT NOT NULL DEFAULT '{}',
                        resultSummary TEXT NOT NULL DEFAULT '',
                        success INTEGER NOT NULL,
                        executionTimeMs INTEGER NOT NULL,
                        resultSize INTEGER NOT NULL DEFAULT 0,
                        agentContext TEXT NOT NULL DEFAULT '',
                        previousToolName TEXT NOT NULL DEFAULT '',
                        sessionId TEXT NOT NULL DEFAULT '',
                        agentMode TEXT NOT NULL DEFAULT '',
                        errorMessage TEXT NOT NULL DEFAULT '',
                        resultQuality REAL NOT NULL DEFAULT 0.5,
                        hourOfDay INTEGER NOT NULL DEFAULT 0,
                        dayOfWeek INTEGER NOT NULL DEFAULT 1,
                        learningNote TEXT NOT NULL DEFAULT '',
                        flaggedForReview INTEGER NOT NULL DEFAULT 0,
                        timestamp INTEGER NOT NULL
                    )
                """.trimIndent())

                val oldTableExists = db.scalarLong(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='tool_execution_log'"
                ) > 0

                if (oldTableExists) {
                    val existingColumns = mutableSetOf<String>()
                    db.query("PRAGMA table_info(tool_execution_log)").use { cursor ->
                        val nameIndex = cursor.getColumnIndex("name")
                        while (cursor.moveToNext()) {
                            existingColumns += cursor.getString(nameIndex)
                        }
                    }

                    val insertColumns = mutableListOf<String>()
                    val selectExpressions = mutableListOf<String>()

                    fun addColumn(column: String, fallback: String) {
                        insertColumns += column
                        selectExpressions += if (existingColumns.contains(column)) column else fallback
                    }

                    if (existingColumns.contains("id")) {
                        insertColumns += "id"
                        selectExpressions += "id"
                    }
                    addColumn("toolName", "''")
                    addColumn("parametersJson", "'{}'")
                    addColumn("resultSummary", "''")
                    addColumn("success", "0")
                    addColumn("executionTimeMs", "0")
                    addColumn("resultSize", "0")
                    addColumn("agentContext", "''")
                    addColumn("previousToolName", "''")
                    addColumn("sessionId", "''")
                    addColumn("agentMode", "''")
                    addColumn("errorMessage", "''")
                    addColumn("resultQuality", "0.5")
                    addColumn("hourOfDay", "0")
                    addColumn("dayOfWeek", "1")
                    addColumn("learningNote", "''")
                    addColumn("flaggedForReview", "0")
                    addColumn("timestamp", "0")

                    db.execSQL(
                        """
                        INSERT INTO tool_execution_log_new (${insertColumns.joinToString(", ")})
                        SELECT ${selectExpressions.joinToString(", ")}
                        FROM tool_execution_log
                        """.trimIndent()
                    )

                    val sourceCount = db.scalarLong("SELECT COUNT(*) FROM tool_execution_log")
                    val targetCount = db.scalarLong("SELECT COUNT(*) FROM tool_execution_log_new")
                    check(targetCount == sourceCount) {
                        "tool_execution_log migration row count mismatch: source=$sourceCount target=$targetCount"
                    }

                    db.execSQL("DROP TABLE tool_execution_log")
                }

                db.execSQL("ALTER TABLE tool_execution_log_new RENAME TO tool_execution_log")

                db.execSQL("CREATE INDEX IF NOT EXISTS index_tool_log_tool ON tool_execution_log(toolName)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tool_log_session ON tool_execution_log(sessionId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tool_log_time ON tool_execution_log(timestamp)")

                // Normalize system_knowledge schema to match Room metadata:
                // no SQL defaults and no indices at v8.
                db.execSQL("DROP INDEX IF EXISTS index_sys_knowledge_type")
                db.execSQL("DROP INDEX IF EXISTS index_sys_knowledge_subject")
                db.execSQL("DROP INDEX IF EXISTS index_sys_knowledge_priority")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS system_knowledge_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        knowledgeType TEXT NOT NULL,
                        subject TEXT NOT NULL,
                        content TEXT NOT NULL,
                        confidence REAL NOT NULL,
                        verificationCount INTEGER NOT NULL,
                        isValid INTEGER NOT NULL,
                        source TEXT NOT NULL,
                        searchTags TEXT NOT NULL,
                        injectionPriority INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )
                """.trimIndent())

                val systemKnowledgeTableExists = db.scalarLong(
                    "SELECT EXISTS(SELECT 1 FROM sqlite_master WHERE type='table' AND name='system_knowledge')"
                ) == 1L
                if (systemKnowledgeTableExists) {
                    val currentTimeMillisExpr = "(strftime('%s','now') * 1000)"
                    val existingColumns = mutableSetOf<String>()
                    db.query("PRAGMA table_info(system_knowledge)").use { cursor ->
                        val nameIndex = cursor.getColumnIndex("name")
                        while (cursor.moveToNext()) {
                            existingColumns += cursor.getString(nameIndex)
                        }
                    }

                    val insertColumns = mutableListOf<String>()
                    val selectExpressions = mutableListOf<String>()

                    fun addColumnWithFallback(column: String, fallback: String) {
                        insertColumns += column
                        selectExpressions += if (existingColumns.contains(column)) column else fallback
                    }

                    if (existingColumns.contains("id")) {
                        insertColumns += "id"
                        selectExpressions += "id"
                    }
                    addColumnWithFallback("knowledgeType", "''")
                    addColumnWithFallback("subject", "''")
                    addColumnWithFallback("content", "''")
                    // Align fallback values with SystemKnowledgeEntry defaults when data is absent.
                    addColumnWithFallback("confidence", "1.0")
                    addColumnWithFallback("verificationCount", "1")
                    addColumnWithFallback("isValid", "1")
                    addColumnWithFallback("source", "'agent_discovery'")
                    addColumnWithFallback("searchTags", "''")
                    addColumnWithFallback("injectionPriority", "5")
                    // If legacy rows are missing timestamps, backfill with migration-time value.
                    addColumnWithFallback("createdAt", currentTimeMillisExpr)
                    addColumnWithFallback("updatedAt", currentTimeMillisExpr)

                    db.execSQL(
                        """
                        INSERT INTO system_knowledge_new (${insertColumns.joinToString(", ")})
                        SELECT ${selectExpressions.joinToString(", ")}
                        FROM system_knowledge
                        """.trimIndent()
                    )

                    val sourceCount = db.scalarLong("SELECT COUNT(*) FROM system_knowledge")
                    val targetCount = db.scalarLong("SELECT COUNT(*) FROM system_knowledge_new")
                    check(targetCount == sourceCount) {
                        "system_knowledge migration row count mismatch: source=$sourceCount target=$targetCount"
                    }

                    db.execSQL("DROP TABLE system_knowledge")
                }

                // Always materialize canonical `system_knowledge`:
                // - if legacy table existed: copied rows then swap
                // - if missing unexpectedly: create an empty valid table instead of crashing
                db.execSQL("ALTER TABLE system_knowledge_new RENAME TO system_knowledge")
            }
        }

        /**
         * Migration from v8 → v9:
         * Adds `messageId` (stable UUID string for each message) and `replyToMessageId`
         * (nullable reference to the messageId of the message being replied to) to the
         * `chat_messages` table. Enables WhatsApp-style threaded replies.
         */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN messageId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN replyToMessageId TEXT")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_chat_messages_messageId ON chat_messages(messageId)")
            }
        }

        /**
         * Migration from v9 → v10:
         * Adds the Agent Brain 2.0 + Rollback + Live Repository Context Engine + Build
         * Doctor Pro tables. All tables are mobile-friendly (≤ 1KB embeddings, LRU
         * eviction columns, indexed candidates instead of vector ops in SQL).
         */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // ─── Agent Brain 2.0: Reflexion Lessons ────────────────────────
                // Index names must match Room's auto-generated format: index_{tableName}_{columnName}.
                // Columns must NOT have SQL DEFAULT clauses unless the entity has
                // @ColumnInfo(defaultValue=...) — otherwise Room's schema validator throws.
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS reflexion_lessons (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        toolName TEXT NOT NULL,
                        lesson TEXT NOT NULL,
                        errorSignature TEXT NOT NULL,
                        embedding BLOB NOT NULL,
                        successContext INTEGER NOT NULL,
                        useCount INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL,
                        lastUsedAt INTEGER NOT NULL,
                        quality REAL NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reflexion_lessons_toolName` ON reflexion_lessons(toolName)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reflexion_lessons_errorSignature` ON reflexion_lessons(errorSignature)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reflexion_lessons_lastUsedAt` ON reflexion_lessons(lastUsedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reflexion_lessons_quality` ON reflexion_lessons(quality)")

                // ─── Agent Brain 2.0: Episodic Memory ──────────────────────────
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS episodic_memory (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        summary TEXT NOT NULL,
                        userIntent TEXT NOT NULL,
                        finalOutcome TEXT NOT NULL,
                        toolsUsedCsv TEXT NOT NULL,
                        embedding BLOB NOT NULL,
                        iterationsCount INTEGER NOT NULL,
                        totalTimeMs INTEGER NOT NULL,
                        sessionId TEXT NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodic_memory_sessionId` ON episodic_memory(sessionId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodic_memory_finalOutcome` ON episodic_memory(finalOutcome)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodic_memory_createdAt` ON episodic_memory(createdAt)")

                // ─── Action Insurance: Rollback Snapshots ──────────────────────
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS rollback_snapshots (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        actionGroupId TEXT NOT NULL,
                        toolName TEXT NOT NULL,
                        filePath TEXT NOT NULL,
                        existedBefore INTEGER NOT NULL,
                        contentBlob BLOB NOT NULL,
                        storedAsDiff INTEGER NOT NULL,
                        originalSizeBytes INTEGER NOT NULL,
                        originalHash TEXT NOT NULL,
                        postEditHash TEXT NOT NULL,
                        reason TEXT NOT NULL,
                        rolledBack INTEGER NOT NULL,
                        pinned INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_rollback_snapshots_actionGroupId` ON rollback_snapshots(actionGroupId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_rollback_snapshots_filePath` ON rollback_snapshots(filePath)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_rollback_snapshots_createdAt` ON rollback_snapshots(createdAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_rollback_snapshots_rolledBack` ON rollback_snapshots(rolledBack)")

                // ─── Live Repository Context Engine: File Index ───────────────
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS repo_file_index (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        scopePath TEXT NOT NULL,
                        filePath TEXT NOT NULL,
                        fileSize INTEGER NOT NULL,
                        fileMtime INTEGER NOT NULL,
                        contentHash TEXT NOT NULL,
                        symbolCount INTEGER NOT NULL,
                        language TEXT NOT NULL,
                        indexedAt INTEGER NOT NULL,
                        skipReason TEXT NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_repo_file_index_scopePath_filePath` ON repo_file_index(scopePath, filePath)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_repo_file_index_scopePath` ON repo_file_index(scopePath)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_repo_file_index_language` ON repo_file_index(language)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_repo_file_index_indexedAt` ON repo_file_index(indexedAt)")

                // ─── Live Repository Context Engine: Symbols ──────────────────
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS repo_symbols (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        scopePath TEXT NOT NULL,
                        symbolKind TEXT NOT NULL,
                        symbolName TEXT NOT NULL,
                        qualifiedName TEXT NOT NULL,
                        filePath TEXT NOT NULL,
                        lineNumber INTEGER NOT NULL,
                        snippet TEXT NOT NULL,
                        language TEXT NOT NULL,
                        visibility TEXT NOT NULL,
                        fileMtime INTEGER NOT NULL,
                        indexedAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_repo_symbols_scopePath` ON repo_symbols(scopePath)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_repo_symbols_symbolName` ON repo_symbols(symbolName)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_repo_symbols_symbolKind` ON repo_symbols(symbolKind)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_repo_symbols_filePath` ON repo_symbols(filePath)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_repo_symbols_qualifiedName` ON repo_symbols(qualifiedName)")

                // ─── Build Doctor Pro: Diagnostics ────────────────────────────
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS build_diagnostics (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        errorFingerprint TEXT NOT NULL,
                        category TEXT NOT NULL,
                        message TEXT NOT NULL,
                        buildCommand TEXT NOT NULL,
                        solutionDiff BLOB NOT NULL,
                        explanation TEXT NOT NULL,
                        occurrenceCount INTEGER NOT NULL,
                        successfulFixCount INTEGER NOT NULL,
                        failedFixCount INTEGER NOT NULL,
                        lastSeenAt INTEGER NOT NULL,
                        lastFixedAt INTEGER NOT NULL,
                        reportedFiles TEXT NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_build_diagnostics_errorFingerprint` ON build_diagnostics(errorFingerprint)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_build_diagnostics_category` ON build_diagnostics(category)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_build_diagnostics_lastSeenAt` ON build_diagnostics(lastSeenAt)")
            }
        }

        private fun SupportSQLiteDatabase.scalarLong(sql: String): Long =
            query(sql).use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else 0L
            }



        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS scheduled_tasks (
                        id TEXT PRIMARY KEY NOT NULL,
                        prompt TEXT NOT NULL,
                        initialDelayMs INTEGER NOT NULL,
                        repeatIntervalMs INTEGER NOT NULL,
                        isRecurring INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL,
                        nextExecutionTime INTEGER NOT NULL,
                        status TEXT NOT NULL,
                        allowWakeLock INTEGER NOT NULL,
                        lastExecutionResult TEXT
                    )
                """.trimIndent())
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN promptTokens INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN completionTokens INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN totalTokens INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN costUSD REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN modelId TEXT")
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE scheduled_tasks ADD COLUMN stateJson TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE chat_sessions ADD COLUMN backgroundKey TEXT")
                db.execSQL("CREATE UNIQUE INDEX index_chat_sessions_backgroundKey ON chat_sessions(backgroundKey)")
            }
        }

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Keep old observations recoverable, but only the latest snapshot active.
                // Distinct learned patterns/dependencies retain their separate contents.
                db.execSQL("CREATE INDEX IF NOT EXISTS index_knowledge_lookup ON system_knowledge(subject, knowledgeType, source)")
                db.execSQL("""
                    UPDATE system_knowledge SET isValid = 0
                    WHERE isValid = 1 AND EXISTS (
                        SELECT 1 FROM system_knowledge AS newer
                        WHERE newer.isValid = 1
                            AND newer.subject = system_knowledge.subject
                            AND newer.knowledgeType = system_knowledge.knowledgeType
                            AND newer.source = system_knowledge.source
                            AND (system_knowledge.knowledgeType NOT IN ('PATTERN', 'TOOL_DEPENDENCY')
                                OR newer.content = system_knowledge.content)
                            AND (newer.updatedAt > system_knowledge.updatedAt
                                OR (newer.updatedAt = system_knowledge.updatedAt AND newer.id > system_knowledge.id))
                    )
                """.trimIndent())
            }
        }

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN metadataJson TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_sessions ADD COLUMN sourceAppPackage TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE chat_sessions ADD COLUMN sourceAppName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE chat_sessions ADD COLUMN externalConversationId TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_chat_sessions_external_source " +
                        "ON chat_sessions(sourceAppPackage, externalConversationId)"
                )
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN sourceContextJson TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS shared_memory_records (
                        recordId TEXT PRIMARY KEY NOT NULL,
                        namespace TEXT NOT NULL,
                        kind TEXT NOT NULL,
                        contentJson TEXT NOT NULL,
                        metadataJson TEXT NOT NULL,
                        sourcePackage TEXT NOT NULL,
                        revision INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        tombstone INTEGER NOT NULL,
                        checksumSha256 TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_shared_memory_records_namespace_updatedAt " +
                        "ON shared_memory_records(namespace, updatedAt)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_shared_memory_records_sourcePackage_updatedAt " +
                        "ON shared_memory_records(sourcePackage, updatedAt)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_shared_memory_records_updatedAt " +
                        "ON shared_memory_records(updatedAt)"
                )
            }
        }

        /** v18: persistent task state. Purely additive: no existing table or row is touched. */
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS agent_tasks (taskId TEXT NOT NULL, sessionId INTEGER, originalRequest TEXT NOT NULL, normalizedObjective TEXT NOT NULL, parentTaskId TEXT, workerId TEXT, constraintsJson TEXT NOT NULL, status TEXT NOT NULL, currentCycle INTEGER NOT NULL, currentStepId TEXT, planRevision INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, heartbeatAt INTEGER NOT NULL, finishStatus TEXT, finishSummary TEXT NOT NULL, completionDigest TEXT NOT NULL, PRIMARY KEY(taskId))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_tasks_sessionId ON agent_tasks (sessionId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_tasks_status ON agent_tasks (status)")
                db.execSQL("CREATE TABLE IF NOT EXISTS agent_task_plans (planId TEXT NOT NULL, taskId TEXT NOT NULL, revision INTEGER NOT NULL, reason TEXT NOT NULL, createdAt INTEGER NOT NULL, supersededAt INTEGER, PRIMARY KEY(planId))")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_agent_task_plans_taskId_revision ON agent_task_plans (taskId, revision)")
                db.execSQL("CREATE TABLE IF NOT EXISTS agent_task_steps (stepId TEXT NOT NULL, planId TEXT NOT NULL, taskId TEXT NOT NULL, stepKey TEXT NOT NULL, ordinal INTEGER NOT NULL, description TEXT NOT NULL, dependsOn TEXT NOT NULL, expectedOutput TEXT NOT NULL, completionCondition TEXT NOT NULL, status TEXT NOT NULL, statusReason TEXT NOT NULL, evidenceIds TEXT NOT NULL, nonToolJustification TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(stepId))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_task_steps_taskId ON agent_task_steps (taskId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_task_steps_planId ON agent_task_steps (planId)")
                db.execSQL("CREATE TABLE IF NOT EXISTS agent_task_cycles (cycleId TEXT NOT NULL, taskId TEXT NOT NULL, seq INTEGER NOT NULL, planRevision INTEGER NOT NULL, stepId TEXT, startedAt INTEGER NOT NULL, endedAt INTEGER, outcome TEXT NOT NULL, summary TEXT NOT NULL, decisionsJson TEXT NOT NULL, PRIMARY KEY(cycleId))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_task_cycles_taskId ON agent_task_cycles (taskId)")
                db.execSQL("CREATE TABLE IF NOT EXISTS agent_task_invocations (invocationId TEXT NOT NULL, callId TEXT NOT NULL, taskId TEXT NOT NULL, cycleId TEXT NOT NULL, stepId TEXT, toolName TEXT NOT NULL, schemaId TEXT NOT NULL, inputSanitized TEXT NOT NULL, inputHash TEXT NOT NULL, effect TEXT NOT NULL, idempotencyKey TEXT NOT NULL, attempt INTEGER NOT NULL, retryOf TEXT, status TEXT NOT NULL, requestedAt INTEGER NOT NULL, startedAt INTEGER, completedAt INTEGER, resultSummary TEXT NOT NULL, resultHash TEXT NOT NULL, resultTruncated INTEGER NOT NULL, resultChars INTEGER NOT NULL, isError INTEGER NOT NULL, errorDetail TEXT NOT NULL, classification TEXT NOT NULL, verification TEXT NOT NULL, seq INTEGER NOT NULL, PRIMARY KEY(invocationId))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_task_invocations_taskId_seq ON agent_task_invocations (taskId, seq)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_task_invocations_taskId_status ON agent_task_invocations (taskId, status)")
                db.execSQL("CREATE TABLE IF NOT EXISTS agent_task_events (seq INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, taskId TEXT NOT NULL, entityType TEXT NOT NULL, entityId TEXT NOT NULL, fromState TEXT NOT NULL, toState TEXT NOT NULL, reason TEXT NOT NULL, at INTEGER NOT NULL, eventKey TEXT NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_agent_task_events_taskId_eventKey ON agent_task_events (taskId, eventKey)")
            }
        }

        /** v19: only plan metadata absent from the existing P1 step rows. */
        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agent_task_plans ADD COLUMN metadataJson TEXT NOT NULL DEFAULT ''")
            }
        }

        /** v20: durable P5 coordinator aggregate, separate from single-agent P2 identities. */
        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS team_runs (teamId TEXT NOT NULL, sessionId INTEGER, updatedAt INTEGER NOT NULL, payload TEXT NOT NULL, PRIMARY KEY(teamId))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_team_runs_sessionId_updatedAt ON team_runs (sessionId, updatedAt)")
            }
        }

        /** v21: local history labels; existing session titles, origins and transcripts stay intact. */
        val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS chat_history_metadata (sessionId INTEGER NOT NULL, topic TEXT NOT NULL, topicOrigin TEXT NOT NULL, serviceTags TEXT NOT NULL, generatedTitle TEXT NOT NULL, titleOrigin TEXT NOT NULL, modelVersion INTEGER NOT NULL, lastUserRowId INTEGER NOT NULL, PRIMARY KEY(sessionId), FOREIGN KEY(sessionId) REFERENCES chat_sessions(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
            }
        }

        /** v22: local model identity only; deleting a session also deletes its pins. */
        val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS auto_model_pins (sessionId INTEGER NOT NULL, scope TEXT NOT NULL, modelId TEXT NOT NULL, PRIMARY KEY(sessionId, scope), FOREIGN KEY(sessionId) REFERENCES chat_sessions(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
            }
        }

        /** v23: temporal memory history; existing rows become valid from creation time. */
        val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val columns = mutableSetOf<String>()
                db.query("PRAGMA table_info(knowledge_snippets)").use { cursor ->
                    val nameIndex = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        columns.add(cursor.getString(nameIndex))
                    }
                }
                if ("validFrom" !in columns) {
                    db.execSQL("ALTER TABLE knowledge_snippets ADD COLUMN validFrom INTEGER NOT NULL DEFAULT 0")
                }
                if ("validTo" !in columns) {
                    db.execSQL("ALTER TABLE knowledge_snippets ADD COLUMN validTo INTEGER")
                }
                if ("recordedAt" !in columns) {
                    db.execSQL("ALTER TABLE knowledge_snippets ADD COLUMN recordedAt INTEGER NOT NULL DEFAULT 0")
                }
                if ("invalidatedAt" !in columns) {
                    db.execSQL("ALTER TABLE knowledge_snippets ADD COLUMN invalidatedAt INTEGER")
                }
                db.execSQL("UPDATE knowledge_snippets SET validFrom = createdAt WHERE validFrom = 0")
                db.execSQL("UPDATE knowledge_snippets SET recordedAt = createdAt WHERE recordedAt = 0")
            }
        }

        /** v24: memory provenance; existing rows keep empty source fields. */
        val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val columns = mutableSetOf<String>()
                db.query("PRAGMA table_info(knowledge_snippets)").use { cursor ->
                    val nameIndex = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        columns.add(cursor.getString(nameIndex))
                    }
                }
                if ("sourceType" !in columns) {
                    db.execSQL("ALTER TABLE knowledge_snippets ADD COLUMN sourceType TEXT NOT NULL DEFAULT ''")
                }
                if ("sourceRef" !in columns) {
                    db.execSQL("ALTER TABLE knowledge_snippets ADD COLUMN sourceRef TEXT NOT NULL DEFAULT ''")
                }
            }
        }

        /** v25: run status is independent metadata, and legacy title suffixes are split once. */
        val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_sessions ADD COLUMN runStatus TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE chat_sessions SET runStatus = trim(substr(title, instr(title, ' • Status: ') + length(' • Status: '))), " +
                    "title = CASE WHEN trim(substr(title, 1, instr(title, ' • Status: ') - 1)) = '' THEN 'New conversation' " +
                    "ELSE trim(substr(title, 1, instr(title, ' • Status: ') - 1)) END " +
                    "WHERE instr(title, ' • Status: ') > 0")
            }
        }
        /** Every migration in order. The database builder and the migration tests use this one list. */
        val ALL_MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9,
            MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16,
            MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21, MIGRATION_21_22, MIGRATION_22_23,
            MIGRATION_23_24, MIGRATION_24_25
        )

        fun getInstance(context: Context): OmniDevDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    OmniDevDatabase::class.java,
                    "omnidev_workspace.db"
                )
                    .addMigrations(*ALL_MIGRATIONS)
                    .build().also { INSTANCE = it }
            }
    }
}
