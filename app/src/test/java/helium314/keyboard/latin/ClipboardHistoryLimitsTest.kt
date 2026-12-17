// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.database.Database
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.GestureDataDao
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.preferences.upgradeRestoredSettings
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ClipboardHistoryLimitsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.prefs()

    @Before
    fun setUp() {
        reset()
        prefs.edit { clear() }
    }

    @After
    fun tearDown() {
        reset()
        prefs.edit { clear() }
    }

    private fun reset() {
        ClipboardDao.resetForTesting()
        Database.resetForTesting()
        context.deleteDatabase(Database.NAME)
        context.deleteDatabase(Database.NAME + BACKUP_SUFFIX)
        File(context.filesDir, "clipboard").deleteRecursively()
    }

    private fun dao(): ClipboardDao = ClipboardDao.getInstance(context)!!

    private fun setRetention(minutes: Int) {
        prefs.edit { putInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, minutes) }
    }

    private fun setCountLimit(count: Int) {
        prefs.edit { putInt(Settings.PREF_CLIPBOARD_HISTORY_COUNT_LIMIT, count) }
    }

    private fun imageClip(name: String) =
        File(ClipboardDao.clipFilesDir, name).apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

    private fun createBackupDb(clipCount: Int, imageFiles: List<File> = emptyList()): File {
        val name = Database.NAME + BACKUP_SUFFIX
        val file = context.getDatabasePath(name)
        context.deleteDatabase(name)
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            db.execSQL(ClipboardDao.CREATE_TABLE)
            db.execSQL(ClipboardDao.ADD_FILE_COLUMN)
            db.execSQL(ClipboardDao.ADD_MIME_TYPE_COLUMN)
            db.execSQL(GestureDataDao.CREATE_TABLE)
            val base = System.currentTimeMillis() - 1_000_000L
            for (i in 0 until clipCount) {
                val image = imageFiles.getOrNull(i)
                db.execSQL(
                    "INSERT INTO CLIPBOARD (TIMESTAMP, PINNED, TEXT, FILE, MIME_TYPE) VALUES (?, ?, ?, ?, ?)",
                    arrayOf<Any?>(base + i, 0, if (image == null) "clip $i" else null, image?.name, image?.let { "image/png" })
                )
            }
            db.version = 3 // keep in sync with Database.VERSION
        } finally {
            db.close()
        }
        return file
    }

    @Test
    fun defaultsAreOneHourAndFiftyClips() {
        assertEquals(ClipboardHistoryLimits.ONE_HOUR, Defaults.PREF_CLIPBOARD_HISTORY_RETENTION_TIME)
        assertEquals(ClipboardHistoryLimits.COUNT_50, Defaults.PREF_CLIPBOARD_HISTORY_COUNT_LIMIT)
    }

    @Test
    fun eachRetentionChoiceExpiresOnlyClipsOlderThanItsLimitAndKeepsPinnedClips() {
        val now = System.currentTimeMillis()
        val dao = dao()
        for (choice in ClipboardHistoryLimits.RETENTION_CHOICES) {
            setRetention(choice)
            dao.clear()
            val old = if (choice == ClipboardHistoryLimits.RETENTION_FOREVER) {
                0L
            } else {
                now - choice * 60_000L - 60_000L
            }
            val recent = if (choice == ClipboardHistoryLimits.RETENTION_FOREVER) {
                1L
            } else {
                now - choice * 60_000L + 60_000L
            }
            dao.insertNewEntry(old, false, "old", null, null, null)
            dao.insertNewEntry(old, true, "pinned", null, null, null)
            dao.insertNewEntry(recent, false, "recent", null, null, null)

            dao.clearOldClips(now = true)

            val texts = dao.getAll().map { it.text }.toSet()
            if (choice == ClipboardHistoryLimits.RETENTION_FOREVER)
                assertTrue("old" in texts, "forever kept the old clip")
            else
                assertFalse("old" in texts, "$choice minutes expired the old clip")
            assertTrue("pinned" in texts, "$choice minutes kept the pinned clip")
            assertTrue("recent" in texts, "$choice minutes kept the recent clip")
        }
    }

    @Test
    fun expiryRunsWhenAClipIsAddedWhileThePanelIsClosed() {
        ShadowSystemClock.advanceBy(10, TimeUnit.SECONDS) // past the 5-second cleanup throttle
        setRetention(ClipboardHistoryLimits.TEN_MINUTES)
        val dao = dao()
        val now = System.currentTimeMillis()
        dao.insertNewEntry(now - 11 * 60_000L, false, "old", null, null, null)

        dao.addClip(now, false, "new")

        assertTrue(dao.getAll().none { it.text == "old" })
        assertTrue(dao.getAll().any { it.text == "new" })
    }

    @Test
    fun oldRetentionValuesMigrateToTheNextChoiceAtOrAboveOrForever() {
        val cases = listOf(
            1 to ClipboardHistoryLimits.TEN_MINUTES,
            10 to ClipboardHistoryLimits.TEN_MINUTES,
            11 to ClipboardHistoryLimits.ONE_HOUR,
            60 to ClipboardHistoryLimits.ONE_HOUR,
            120 to ClipboardHistoryLimits.ONE_DAY,
            121 to ClipboardHistoryLimits.RETENTION_FOREVER,
        )
        for ((old, expected) in cases) {
            prefs.edit { clear() }
            setRetention(old)
            ClipboardHistoryLimits.migrateRetentionTime(prefs)
            assertEquals(
                expected,
                prefs.getInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, -1),
                "old value $old"
            )
            // Running again must leave the migrated value alone.
            ClipboardHistoryLimits.migrateRetentionTime(prefs)
            assertEquals(
                expected,
                prefs.getInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, -1),
                "migrating old value $old twice"
            )
        }
    }

    @Test
    fun versionCheckMigratesEvenWhenTheVersionCodeIsUnchanged() {
        prefs.edit {
            putInt(Settings.PREF_VERSION_CODE, BuildConfig.VERSION_CODE)
            putInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, 30)
        }

        checkVersionUpgrade(context)

        assertEquals(
            ClipboardHistoryLimits.ONE_HOUR,
            prefs.getInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, -1)
        )
    }

    @Test
    fun countLimitDeletesOldestUnpinnedClipsAndImageFilesButNeverPinnedClips() {
        setCountLimit(10)
        val dao = dao()
        val base = System.currentTimeMillis() - 100_000L
        val pinnedFile = imageClip("pinned.png")
        dao.insertNewEntry(base, true, "pinned clip", pinnedFile.name, listOf("image/png"), null)

        val oldestFiles = mutableListOf<File>()
        for (i in 0 until 12) {
            val timestamp = base + 1_000L + i
            if (i < 2) {
                val file = imageClip("clip$i.png")
                oldestFiles += file
                dao.insertNewEntry(timestamp, false, null, file.name, listOf("image/png"), null)
            } else {
                dao.insertNewEntry(timestamp, false, "clip $i", null, null, null)
            }
        }

        assertEquals(11, dao.count())
        val remaining = dao.getAll()
        assertEquals(1, remaining.count { it.isPinned })
        assertEquals(10, remaining.count { !it.isPinned })
        assertTrue(remaining.any { it.text == "pinned clip" && it.isPinned })
        assertTrue(remaining.any { it.text == "clip 2" })
        assertTrue(remaining.any { it.text == "clip 11" })
        assertTrue(remaining.none { it.text == "clip 0" || it.text == "clip 1" })
        for (file in oldestFiles) {
            assertFalse(file.exists(), "${file.name} should be deleted with its clip")
            assertTrue(remaining.none { it.filename == file.name })
        }
        assertTrue(pinnedFile.exists(), "the pinned image must stay")
    }

    @Test
    fun noCountLimitKeepsEveryClip() {
        setCountLimit(ClipboardHistoryLimits.COUNT_NO_LIMIT)
        val dao = dao()
        val base = System.currentTimeMillis() - 100_000L
        dao.insertNewEntry(base, true, "pinned clip", null, null, null)
        for (i in 0 until 60) {
            dao.insertNewEntry(base + 1_000L + i, false, "clip $i", null, null, null)
        }

        assertEquals(61, dao.count())
        assertTrue(dao.getAll().any { it.text == "clip 0" })
        assertTrue(dao.getAll().any { it.text == "clip 59" })
        assertTrue(dao.getAll().any { it.text == "pinned clip" && it.isPinned })
    }

    @Test
    fun upgradeFromForeverRetentionSetsCountLimitToNoLimit() {
        prefs.edit {
            putInt(Settings.PREF_VERSION_CODE, BuildConfig.VERSION_CODE)
            putInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, 121)
        }

        checkVersionUpgrade(context)

        assertEquals(
            ClipboardHistoryLimits.RETENTION_FOREVER,
            prefs.getInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, -1)
        )
        assertEquals(
            ClipboardHistoryLimits.COUNT_NO_LIMIT,
            prefs.getInt(Settings.PREF_CLIPBOARD_HISTORY_COUNT_LIMIT, -1)
        )
    }

    @Test
    fun restoreOldForeverBackupKeepsAllClips() {
        val dao = dao()
        val imageFiles = (0 until 10).map { imageClip("restore$it.png") }
        val backup = createBackupDb(60, imageFiles)
        prefs.edit {
            clear()
            putInt(Settings.PREF_VERSION_CODE, BuildConfig.VERSION_CODE)
            putInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, 121)
        }

        Database.copyFromDb(backup, context)
        assertEquals(60, dao.count(), "the restore must not trim clips before settings are migrated")

        upgradeRestoredSettings(context)
        assertEquals(60, dao.count(), "the restored settings say no limit")
        assertTrue(dao.getAll().any { it.text == "clip 59" })
        for (file in imageFiles)
            assertTrue(file.exists(), "${file.name} should survive the restore")
    }

    @Test
    fun restoreAppliesRestoredCountLimitOnlyAfterSettingsAreInPlace() {
        val dao = dao()
        val backup = createBackupDb(60)
        prefs.edit {
            clear()
            putInt(Settings.PREF_VERSION_CODE, BuildConfig.VERSION_CODE)
            putInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, ClipboardHistoryLimits.ONE_HOUR)
            putInt(Settings.PREF_CLIPBOARD_HISTORY_COUNT_LIMIT, ClipboardHistoryLimits.COUNT_25)
        }

        Database.copyFromDb(backup, context)
        assertEquals(60, dao.count(), "the restore must not trim clips before settings are applied")

        upgradeRestoredSettings(context)
        assertEquals(25, dao.count(), "the restored count limit is applied once after the restore")
    }

    companion object {
        private const val BACKUP_SUFFIX = "_test_backup"
    }
}
