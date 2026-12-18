// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.typinglog

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

@RunWith(RobolectricTestRunner::class)
class TypingLogStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var store: SqliteTypingLog

    @Before fun setUp() {
        TypingLogs.resetForTesting()
        deleteDatabase()
        store = SqliteTypingLog(context)
    }

    @After fun tearDown() {
        if (::store.isInitialized) store.closeForTesting()
        TypingLogs.resetForTesting()
        deleteDatabase()
    }

    private fun deleteDatabase() {
        val file = TypingLogs.databaseFile(context)
        file.delete()
        listOf("-wal", "-shm", "-journal").forEach { java.io.File(file.path + it).delete() }
    }

    private fun count(table: String): Int =
        store.databaseForTesting().rawQuery("SELECT COUNT(*) FROM $table", null).use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    private fun jsonArray(value: String): List<String> {
        val array = JSONArray(value)
        return (0 until array.length()).map { array.getString(it) }
    }

    @Test fun recordsEveryEventKindWithItsFields() {
        store.recordCommit(123L, "en-US", "teh", "the", "hello ", listOf("teh", "the"), listOf("there", "then"), 1)
        store.recordLetter(124L, "t", -0.25f, 0.125f)
        store.recordAutocorrect(125L, "teh", "the")
        store.recordUndo(126L, "the", "teh")
        store.recordZhuyinPick(127L, "ㄋㄧˇ", listOf("你", "妳"), 1, "妳", false)
        store.awaitIdleForTesting()

        store.databaseForTesting().rawQuery(
            "SELECT time_ms, language, typed_text, committed_text, context_before, offered, predicted, used_index FROM commits",
            null
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(123L, cursor.getLong(0))
            assertEquals("en-US", cursor.getString(1))
            assertEquals("teh", cursor.getString(2))
            assertEquals("the", cursor.getString(3))
            assertEquals("hello ", cursor.getString(4))
            assertEquals(listOf("teh", "the"), jsonArray(cursor.getString(5)))
            assertEquals(listOf("there", "then"), jsonArray(cursor.getString(6)))
            assertEquals(1, cursor.getInt(7))
        }

        store.databaseForTesting().rawQuery(
            "SELECT time_ms, letter, x_offset, y_offset FROM letters", null
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(124L, cursor.getLong(0))
            assertEquals("t", cursor.getString(1))
            assertEquals(-0.25f, cursor.getFloat(2), 0.0001f)
            assertEquals(0.125f, cursor.getFloat(3), 0.0001f)
        }

        store.databaseForTesting().rawQuery(
            "SELECT typed_text, corrected_text FROM autocorrections", null
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("teh", cursor.getString(0))
            assertEquals("the", cursor.getString(1))
        }

        store.databaseForTesting().rawQuery(
            "SELECT corrected_text, restored_text FROM undos", null
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("the", cursor.getString(0))
            assertEquals("teh", cursor.getString(1))
        }

        store.databaseForTesting().rawQuery(
            "SELECT reading, candidates, picked_index, picked_text, partial FROM zhuyin_picks", null
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("ㄋㄧˇ", cursor.getString(0))
            assertEquals(listOf("你", "妳"), jsonArray(cursor.getString(1)))
            assertEquals(1, cursor.getInt(2))
            assertEquals("妳", cursor.getString(3))
            assertEquals(0, cursor.getInt(4))
        }
    }

    @Test fun noPredictionIsStoredAsAnEmptyString() {
        store.recordCommit(1L, "en-US", "a", "a", "", listOf("a"), emptyList(), -1)
        store.awaitIdleForTesting()

        store.databaseForTesting().rawQuery("SELECT predicted FROM commits", null).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("", cursor.getString(0))
        }
    }

    @Test fun freshDatabaseHasThePredictedColumn() {
        store.recordCommit(1L, "en-US", "a", "a", "", listOf("a"), emptyList(), -1)
        store.awaitIdleForTesting()

        val db = store.databaseForTesting()
        assertEquals(2, db.version)
        val columns = mutableListOf<String>()
        db.rawQuery("PRAGMA table_info(commits)", null).use { cursor ->
            while (cursor.moveToNext()) {
                columns += cursor.getString(cursor.getColumnIndexOrThrow("name"))
            }
        }
        assertTrue("predicted" in columns)
    }

    @Test fun upgradingVersion1KeepsRowsAndAddsEmptyPredicted() {
        val file = TypingLogs.databaseFile(context)
        context.noBackupFilesDir.mkdirs()
        val old = SQLiteDatabase.openOrCreateDatabase(file, null)
        old.execSQL(
            """
            CREATE TABLE commits (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                time_ms INTEGER NOT NULL,
                language TEXT NOT NULL,
                typed_text TEXT NOT NULL,
                committed_text TEXT NOT NULL,
                context_before TEXT NOT NULL,
                offered TEXT NOT NULL,
                used_index INTEGER NOT NULL
            )
            """.trimIndent()
        )
        old.execSQL(
            "INSERT INTO commits (time_ms, language, typed_text, committed_text, context_before, offered, used_index) " +
                "VALUES (1, 'en-US', 'old', 'old', '', '[\"old\"]', -1)"
        )
        old.version = 1
        old.close()

        store.recordCommit(2L, "en-US", "new", "new", "", listOf("new"), listOf("next"), 0)
        store.awaitIdleForTesting()

        val db = store.databaseForTesting()
        assertEquals(2, db.version)
        db.rawQuery("SELECT typed_text, predicted FROM commits ORDER BY id", null).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("old", cursor.getString(0))
            assertEquals("", cursor.getString(1))
            assertTrue(cursor.moveToNext())
            assertEquals("new", cursor.getString(0))
            assertEquals(listOf("next"), jsonArray(cursor.getString(1)))
            assertFalse(cursor.moveToNext())
        }
    }

    @Test fun upgradingVersion1WithPredictedColumnKeepsRowsAndSucceeds() {
        val file = TypingLogs.databaseFile(context)
        context.noBackupFilesDir.mkdirs()
        val old = SQLiteDatabase.openOrCreateDatabase(file, null)
        old.execSQL(
            """
            CREATE TABLE commits (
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
        old.execSQL(
            "INSERT INTO commits (time_ms, language, typed_text, committed_text, context_before, offered, used_index, predicted) " +
                "VALUES (1, 'en-US', 'old', 'old', '', '[\"old\"]', -1, '[\"next\"]')"
        )
        old.version = 1
        old.close()

        store.recordCommit(2L, "en-US", "new", "new", "", listOf("new"), listOf("later"), 0)
        store.awaitIdleForTesting()

        val db = store.databaseForTesting()
        assertEquals(2, db.version)
        db.rawQuery("SELECT typed_text, predicted FROM commits ORDER BY id", null).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("old", cursor.getString(0))
            assertEquals(listOf("next"), jsonArray(cursor.getString(1)))
            assertTrue(cursor.moveToNext())
            assertEquals("new", cursor.getString(0))
            assertEquals(listOf("later"), jsonArray(cursor.getString(1)))
            assertFalse(cursor.moveToNext())
        }
    }

    @Test fun clearEmptiesEveryTable() {
        store.recordCommit(1L, "en-US", "a", "a", "", listOf("a"), emptyList(), -1)
        store.recordLetter(2L, "a", 0f, 0f)
        store.recordAutocorrect(3L, "a", "b")
        store.recordUndo(4L, "b", "a")
        store.recordZhuyinPick(5L, "ㄅ", listOf("八"), 0, "八", false)
        store.awaitIdleForTesting()

        store.clear()
        store.awaitIdleForTesting()

        listOf("commits", "letters", "autocorrections", "undos", "zhuyin_picks").forEach {
            assertEquals(0, count(it), "$it should be empty after clear")
        }
    }

    @Test fun exportWritesTheDatabase() {
        store.recordCommit(1L, "en-US", "a", "a", "", listOf("a"), listOf("and", "the"), -1)
        store.awaitIdleForTesting()
        val output = ByteArrayOutputStream()
        val done = CountDownLatch(1)

        store.export(output) { done.countDown() }

        assertTrue(done.await(10, TimeUnit.SECONDS))
        val bytes = output.toByteArray()
        assertTrue(bytes.size > 16)
        assertEquals("SQLite format 3\u0000", String(bytes, 0, 16, Charsets.ISO_8859_1))

        val exported = java.io.File(context.cacheDir, "typing-log-export-test.db")
        exported.delete()
        try {
            exported.writeBytes(bytes)
            val db = SQLiteDatabase.openDatabase(exported.path, null, SQLiteDatabase.OPEN_READONLY)
            try {
                db.rawQuery("SELECT typed_text, predicted FROM commits", null).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("a", cursor.getString(0))
                    assertEquals(listOf("and", "the"), jsonArray(cursor.getString(1)))
                }
            } finally {
                db.close()
            }
        } finally {
            exported.delete()
        }
    }

    @Test fun databaseLivesOutsideBothBackups() {
        store.recordCommit(1L, "en-US", "a", "a", "", listOf("a"), emptyList(), -1)
        store.awaitIdleForTesting()

        assertTrue(store.databaseFile.isFile)
        assertEquals(context.noBackupFilesDir, store.databaseFile.parentFile)
        assertFalse(java.io.File(context.filesDir, TypingLogs.DATABASE_NAME).exists())
        assertEquals(store.databaseFile, TypingLogs.databaseFile(context))
    }
}
