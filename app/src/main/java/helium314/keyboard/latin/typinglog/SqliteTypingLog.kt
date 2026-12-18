// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.typinglog

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import helium314.keyboard.latin.utils.Log
import org.json.JSONArray
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Append-only SQLite storage for [TypingLog].
 *
 * The database lives in the app's no-backup directory at the fixed path
 * `no_backup/typing_log.db`, so Android backup leaves it out and a debug build
 * can pull it with `run-as`. HeliBoard's own settings backup only walks
 * `filesDir`, so it never sees this file either.
 *
 * Every write runs on one background thread, in order: typing never waits for
 * the disk, and export and clear see the records queued before them.
 */
class SqliteTypingLog(context: Context) : TypingLog {
    private companion object {
        const val TAG = "SqliteTypingLog"
        const val DATABASE_NAME = "typing_log.db"
        const val DATABASE_VERSION = 3

        const val TABLE_COMMITS = "commits"
        const val TABLE_LETTERS = "letters"
        const val TABLE_AUTOCORRECTIONS = "autocorrections"
        const val TABLE_UNDOS = "undos"
        const val TABLE_DELETES = "deletes"
        const val TABLE_ZHUYIN_PICKS = "zhuyin_picks"
    }

    private val appContext = context.applicationContext
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "typing-log").apply { isDaemon = true }
    }

    /** The fixed database path, for `run-as` and tests. */
    val databaseFile: File
        get() = File(appContext.noBackupFilesDir, DATABASE_NAME)

    private val database: SQLiteDatabase by lazy {
        appContext.noBackupFilesDir.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(databaseFile, null).also { db ->
            val oldVersion = db.version
            if (oldVersion != DATABASE_VERSION) {
                db.beginTransaction()
                try {
                    if (oldVersion != 0) migrate(db, oldVersion)
                    createSchema(db)
                    db.version = DATABASE_VERSION
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
        }
    }

    private fun migrate(db: SQLiteDatabase, oldVersion: Int) {
        if (oldVersion < 2 && !hasColumn(db, TABLE_COMMITS, "predicted")) {
            db.execSQL(
                "ALTER TABLE $TABLE_COMMITS ADD COLUMN predicted TEXT NOT NULL DEFAULT ''"
            )
        }
        if (oldVersion < 3) {
            // A version 3 build may have created this table before a downgrade; its clear-log
            // does not know about it, so drop any leftover rows instead of keeping them.
            db.execSQL("DROP TABLE IF EXISTS $TABLE_DELETES")
            createDeletesTable(db)
        }
    }

    private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean {
        db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) {
                if (cursor.getString(nameIndex) == column) return true
            }
        }
        return false
    }

    private fun createSchema(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_COMMITS (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                time_ms INTEGER NOT NULL,
                language TEXT NOT NULL,
                typed_text TEXT NOT NULL,
                committed_text TEXT NOT NULL,
                context_before TEXT NOT NULL,
                offered TEXT NOT NULL,
                used_index INTEGER NOT NULL,
                predicted TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_LETTERS (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                time_ms INTEGER NOT NULL,
                letter TEXT NOT NULL,
                x_offset REAL NOT NULL,
                y_offset REAL NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_AUTOCORRECTIONS (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                time_ms INTEGER NOT NULL,
                typed_text TEXT NOT NULL,
                corrected_text TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_UNDOS (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                time_ms INTEGER NOT NULL,
                corrected_text TEXT NOT NULL,
                restored_text TEXT NOT NULL
            )
            """.trimIndent()
        )
        createDeletesTable(db)
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_ZHUYIN_PICKS (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                time_ms INTEGER NOT NULL,
                reading TEXT NOT NULL,
                candidates TEXT NOT NULL,
                picked_index INTEGER NOT NULL,
                picked_text TEXT NOT NULL,
                partial INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun createDeletesTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_DELETES (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                time_ms INTEGER NOT NULL,
                count INTEGER NOT NULL,
                kind TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun submit(table: String, block: (SQLiteDatabase) -> Unit) {
        executor.execute {
            try {
                block(database)
                Log.d(TAG, "Recorded $table event")
            } catch (error: Throwable) {
                // Never put record contents in the log.
                Log.w(TAG, "Could not write a $table event", error)
            }
        }
    }

    override fun recordCommit(
        timeMs: Long,
        language: String,
        typedText: String,
        committedText: String,
        contextBefore: String,
        offered: List<String>,
        predicted: List<String>,
        usedIndex: Int
    ) {
        submit(TABLE_COMMITS) { db ->
            val predictedJson = if (predicted.isEmpty()) "" else JSONArray(predicted).toString()
            db.execSQL(
                "INSERT INTO $TABLE_COMMITS " +
                    "(time_ms, language, typed_text, committed_text, context_before, offered, used_index, predicted) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any>(
                    timeMs, language, typedText, committedText, contextBefore,
                    JSONArray(offered).toString(), usedIndex, predictedJson
                )
            )
        }
    }

    override fun recordLetter(timeMs: Long, letter: String, xOffset: Float, yOffset: Float) {
        submit(TABLE_LETTERS) { db ->
            db.execSQL(
                "INSERT INTO $TABLE_LETTERS (time_ms, letter, x_offset, y_offset) VALUES (?, ?, ?, ?)",
                arrayOf<Any>(timeMs, letter, xOffset, yOffset)
            )
        }
    }

    override fun recordAutocorrect(timeMs: Long, typedText: String, correctedText: String) {
        submit(TABLE_AUTOCORRECTIONS) { db ->
            db.execSQL(
                "INSERT INTO $TABLE_AUTOCORRECTIONS (time_ms, typed_text, corrected_text) VALUES (?, ?, ?)",
                arrayOf<Any>(timeMs, typedText, correctedText)
            )
        }
    }

    override fun recordUndo(timeMs: Long, correctedText: String, restoredText: String) {
        submit(TABLE_UNDOS) { db ->
            db.execSQL(
                "INSERT INTO $TABLE_UNDOS (time_ms, corrected_text, restored_text) VALUES (?, ?, ?)",
                arrayOf<Any>(timeMs, correctedText, restoredText)
            )
        }
    }

    override fun recordDelete(timeMs: Long, count: Int, kind: DeleteKind) {
        submit(TABLE_DELETES) { db ->
            db.execSQL(
                "INSERT INTO $TABLE_DELETES (time_ms, count, kind) VALUES (?, ?, ?)",
                arrayOf<Any>(timeMs, count, kind.value)
            )
        }
    }

    override fun recordZhuyinPick(
        timeMs: Long,
        reading: String,
        candidates: List<String>,
        pickedIndex: Int,
        pickedText: String,
        partial: Boolean
    ) {
        submit(TABLE_ZHUYIN_PICKS) { db ->
            db.execSQL(
                "INSERT INTO $TABLE_ZHUYIN_PICKS " +
                    "(time_ms, reading, candidates, picked_index, picked_text, partial) VALUES (?, ?, ?, ?, ?, ?)",
                arrayOf<Any>(timeMs, reading, JSONArray(candidates).toString(), pickedIndex, pickedText, if (partial) 1 else 0)
            )
        }
    }

    override fun clear() {
        submit("clear") { db ->
            db.beginTransaction()
            try {
                db.delete(TABLE_COMMITS, null, null)
                db.delete(TABLE_LETTERS, null, null)
                db.delete(TABLE_AUTOCORRECTIONS, null, null)
                db.delete(TABLE_UNDOS, null, null)
                db.delete(TABLE_DELETES, null, null)
                db.delete(TABLE_ZHUYIN_PICKS, null, null)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            // Rebuild the file so deleted text does not linger in free pages.
            db.execSQL("VACUUM")
        }
    }

    override fun export(output: OutputStream, onFinished: () -> Unit) {
        executor.execute {
            try {
                database.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
                FileInputStream(databaseFile).use { input -> input.copyTo(output) }
                output.flush()
            } catch (error: Throwable) {
                Log.w(TAG, "Could not export the typing log", error)
            } finally {
                try {
                    output.close()
                } catch (error: Throwable) {
                    Log.w(TAG, "Could not close the exported typing log", error)
                }
                onFinished()
            }
        }
    }

    /** Runs after every record queued so far, for tests. */
    fun awaitIdleForTesting() {
        val latch = java.util.concurrent.CountDownLatch(1)
        executor.execute { latch.countDown() }
        latch.await(10, TimeUnit.SECONDS)
    }

    /** The open database, for tests that check the stored rows. */
    fun databaseForTesting(): SQLiteDatabase = database

    /** Stops the worker, for tests. */
    fun closeForTesting() {
        awaitIdleForTesting()
        executor.shutdown()
        if (database.isOpen) database.close()
    }
}
