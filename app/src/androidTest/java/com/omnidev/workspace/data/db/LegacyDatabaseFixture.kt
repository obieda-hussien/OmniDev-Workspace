package com.omnidev.workspace.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory

/**
 * Builds fixture databases that really are the schema of a legacy version: the unchanged v1 core tables, then
 * every shipped migration in order.
 *
 * A database built from the current entities and pushed back with `PRAGMA user_version` is still the current
 * schema, so a migration that adds a column fails on it with "duplicate column name" and proves nothing about
 * the upgrade it is supposed to cover. Starting from the v1 core keeps the fixture honest: the version it
 * reports is the version its tables are.
 */
object LegacyDatabaseFixture {
    /** The v1 schema: the three tables the first release shipped, before any migration touched them. */
    private val CORE_V1 = listOf(
        "CREATE TABLE knowledge_snippets (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, category TEXT NOT NULL, content TEXT NOT NULL, tags TEXT NOT NULL, createdAt INTEGER NOT NULL)",
        "CREATE TABLE chat_sessions (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, lastUpdated INTEGER NOT NULL, createdAt INTEGER NOT NULL)",
        "CREATE TABLE chat_messages (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, sessionId INTEGER NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, timestamp INTEGER NOT NULL, FOREIGN KEY(sessionId) REFERENCES chat_sessions(id) ON UPDATE NO ACTION ON DELETE CASCADE)",
        "CREATE INDEX index_chat_messages_sessionId ON chat_messages(sessionId)"
    )

    private val latestVersion get() = OmniDevDatabase.ALL_MIGRATIONS.maxOf { it.endVersion }

    /**
     * Creates [name] at [version]: v1 core first, then every migration from 1 up to [version]. Any later
     * migration still has to run when the fixture is opened with Room and [OmniDevDatabase.ALL_MIGRATIONS].
     */
    fun create(context: Context, name: String, version: Int) {
        require(version in 1..latestVersion) { "v$version is not a shipped schema version" }
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        CORE_V1.forEach { db.execSQL(it) }
                        for (next in 1 until version) {
                            OmniDevDatabase.ALL_MIGRATIONS.single { it.startVersion == next }.migrate(db)
                        }
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        error("$name was expected to be created at v$version, not upgraded from v$oldVersion")
                    }
                })
                .build()
        )
        helper.writableDatabase
        helper.close()
    }

    /** Runs [statements] against the fixture directly, for rows the legacy schema accepts as it stands. */
    fun seed(context: Context, name: String, statements: List<String>) = write(context, name) { db ->
        statements.forEach { db.execSQL(it) }
    }

    /**
     * Copies rows from another database file into the fixture with SQLite's ATTACH form, so a fixture can hold
     * the rows real code wrote instead of hand-typed literals. Copy each table with the columns its legacy
     * schema has; a table that gained columns later must name them.
     */
    fun copyFrom(context: Context, name: String, sourceName: String, statements: List<String>) =
        write(context, name, transactional = false) { db ->
            db.execSQL("ATTACH DATABASE ? AS fixture_source", arrayOf<Any>(context.getDatabasePath(sourceName).path))
            statements.forEach { db.execSQL(it) }
            db.execSQL("DETACH DATABASE fixture_source")
        }

    /** ATTACH is refused inside a transaction, so the copy path opens its own statement scope. */
    private fun write(context: Context, name: String, transactional: Boolean = true, block: (SQLiteDatabase) -> Unit) {
        val path = context.getDatabasePath(name).path
        val db = SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            if (!transactional) {
                block(db)
                return
            }
            db.beginTransaction()
            try {
                block(db)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            db.close()
        }
    }
}
