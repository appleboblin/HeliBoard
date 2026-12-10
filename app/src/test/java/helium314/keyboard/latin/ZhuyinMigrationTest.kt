// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.latin.common.Constants.Separators
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsSubtype.Companion.toSettingsSubtype
import helium314.keyboard.latin.utils.LayoutType
import helium314.keyboard.latin.utils.ZhuyinMigration
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.zhuyin.ZhuyinEngine
import io.github.appleboblin.zhuyin.android.SqliteUserDictionaryStore
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The one-time move from the old Bopomofo names to Zhuyin. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowInputMethodManager2::class])
class ZhuyinMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.prefs()

    private val oldLayouts = "KeyboardLayoutSet=MAIN:bopomofo|SYMBOLS:bopomofo_symbols" +
        "|MORE_SYMBOLS:bopomofo_symbols_shift|FUNCTIONAL:functional_keys_bopomofo"
    private val oldSubtype = "zh-TW${Separators.SET}$oldLayouts,BuiltInNumberRow,NoShiftKey," +
        "PopupOrder=layout:true,HintOrder=layout:true,EmojiCapable"

    private val oldDatabase get() = context.getDatabasePath(ZhuyinMigration.OLD_DATABASE)
    private val newDatabase get() = context.getDatabasePath(ZhuyinMigration.NEW_DATABASE)

    @Before
    fun clearState() {
        ZhuyinEngine.resetForTesting()
        prefs.edit().clear().commit()
        listOf(oldDatabase, newDatabase, oldDatabase.wal(), newDatabase.wal()).forEach { it.delete() }
    }

    @After
    fun removeFiles() {
        ZhuyinEngine.resetForTesting()
        prefs.edit().clear().commit()
        listOf(oldDatabase, newDatabase, oldDatabase.wal(), newDatabase.wal()).forEach { it.delete() }
    }

    private fun File.wal() = File(path + "-wal")

    private fun File.writeDatabase(content: String) {
        parentFile?.mkdirs()
        writeText(content)
    }

    /**
     * The shape an old install had: the word list and its learned picks in one
     * database file, at schema version 1. The current store would put learning
     * in its own file, which no old install has, so it cannot build this fixture.
     */
    private fun File.writeLegacyDatabase(word: String) {
        parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(this, null).use { db ->
            db.execSQL(
                """
                CREATE TABLE user_dictionary (
                    _id INTEGER PRIMARY KEY AUTOINCREMENT,
                    zhuyin TEXT NOT NULL,
                    word TEXT NOT NULL,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL,
                    UNIQUE(zhuyin, word)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX idx_user_dict_zhuyin ON user_dictionary(zhuyin)")
            db.execSQL("CREATE INDEX idx_user_dict_word ON user_dictionary(word)")
            db.execSQL(
                """
                CREATE TABLE candidate_learning (
                    reading TEXT NOT NULL,
                    word TEXT NOT NULL,
                    selection_count INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL,
                    PRIMARY KEY(reading, word)
                )
                """.trimIndent()
            )
            db.execSQL(
                "INSERT INTO user_dictionary (zhuyin, word, created_at, updated_at) VALUES (?, ?, 1, 1)",
                arrayOf<Any>("ㄋㄧˇ", word)
            )
            db.execSQL(
                "INSERT INTO candidate_learning (reading, word, selection_count, updated_at) " +
                    "VALUES (?, ?, 1, 1)",
                arrayOf<Any>("ㄋㄧˇ", word)
            )
            db.version = 1
        }
    }

    @Test
    fun migrationKeepsTheEnabledSubtypeTheLearnedWordsAndTheSavedChoices() {
        oldDatabase.writeDatabase("learned words")
        oldDatabase.wal().writeText("uncheckpointed")
        // On a phone these values are there before the app starts. Written while it runs, the
        // additional subtypes would make Settings reload the enabled ones, and outside debug mode
        // that drops the old layout before the migration sees it. Backup restore stops it too.
        Settings.getInstance().stopListener()
        prefs.edit {
            putString(Settings.PREF_ENABLED_SUBTYPES, oldSubtype)
            putString(Settings.PREF_SELECTED_SUBTYPE, oldSubtype)
            putString(
                Settings.PREF_ADDITIONAL_SUBTYPES,
                "de${Separators.SET}KeyboardLayoutSet=MAIN:qwerty${Separators.SETS}$oldSubtype"
            )
            putString(Settings.PREF_SAVED_APP_SUBTYPE_PREFIX + "com.example", oldSubtype)
            putString(Settings.PREF_LAYOUT_PREFIX + LayoutType.MAIN.name, "bopomofo")
            putString(Settings.PREF_LAYOUT_PREFIX + LayoutType.SYMBOLS.name, "bopomofo_symbols")
            putString(Settings.PREF_LAYOUT_PREFIX + LayoutType.MORE_SYMBOLS.name, "bopomofo_symbols_shift")
            putString(Settings.PREF_LAYOUT_PREFIX + LayoutType.FUNCTIONAL.name, "functional_keys_bopomofo")
            putString(Settings.PREF_LAYOUT_PREFIX + LayoutType.NUMBER.name, "number")
        }
        Settings.getInstance().startListener()

        ZhuyinMigration.migrate(context)

        assertFalse(oldDatabase.exists())
        assertFalse(oldDatabase.wal().exists())
        assertEquals("learned words", newDatabase.readText())
        assertEquals("uncheckpointed", newDatabase.wal().readText())

        val enabled = prefs.getString(Settings.PREF_ENABLED_SUBTYPES, null)!!.toSettingsSubtype()
        assertEquals("zhuyin", enabled.mainLayoutName())
        assertEquals("zhuyin_symbols", enabled.layoutName(LayoutType.SYMBOLS))
        assertEquals("zhuyin_symbols_shift", enabled.layoutName(LayoutType.MORE_SYMBOLS))
        assertEquals("functional_keys_zhuyin", enabled.layoutName(LayoutType.FUNCTIONAL))
        assertEquals(enabled, prefs.getString(Settings.PREF_SELECTED_SUBTYPE, null)!!.toSettingsSubtype())

        val additional = prefs.getString(Settings.PREF_ADDITIONAL_SUBTYPES, null)!!
            .split(Separators.SETS).map { it.toSettingsSubtype() }
        assertEquals("qwerty", additional[0].mainLayoutName())
        assertEquals("zhuyin", additional[1].mainLayoutName())
        assertEquals("zhuyin_symbols", additional[1].layoutName(LayoutType.SYMBOLS))
        assertEquals("zhuyin_symbols_shift", additional[1].layoutName(LayoutType.MORE_SYMBOLS))
        assertEquals("functional_keys_zhuyin", additional[1].layoutName(LayoutType.FUNCTIONAL))

        val saved = prefs.getString(Settings.PREF_SAVED_APP_SUBTYPE_PREFIX + "com.example", null)!!
            .toSettingsSubtype()
        assertEquals("zhuyin", saved.mainLayoutName())
        assertEquals("zhuyin_symbols", saved.layoutName(LayoutType.SYMBOLS))

        assertEquals("zhuyin", prefs.getString(Settings.PREF_LAYOUT_PREFIX + LayoutType.MAIN.name, null))
        assertEquals("zhuyin_symbols", prefs.getString(Settings.PREF_LAYOUT_PREFIX + LayoutType.SYMBOLS.name, null))
        assertEquals(
            "zhuyin_symbols_shift",
            prefs.getString(Settings.PREF_LAYOUT_PREFIX + LayoutType.MORE_SYMBOLS.name, null)
        )
        assertEquals(
            "functional_keys_zhuyin",
            prefs.getString(Settings.PREF_LAYOUT_PREFIX + LayoutType.FUNCTIONAL.name, null)
        )
        assertEquals("number", prefs.getString(Settings.PREF_LAYOUT_PREFIX + LayoutType.NUMBER.name, null))

        // Nothing in the settings still names the old layouts.
        assertTrue(prefs.all.values.filterIsInstance<String>().none { it.contains("bopomofo") })
    }

    @Test
    fun migrationDoesNotReplaceADatabaseThatAlreadyHasTheNewName() {
        oldDatabase.writeDatabase("old")
        newDatabase.writeDatabase("new")

        ZhuyinMigration.migrate(context)

        assertTrue(oldDatabase.exists())
        assertEquals("old", oldDatabase.readText())
        assertEquals("new", newDatabase.readText())
    }

    @Test
    fun theDatabaseIsRenamedAfterALockedFirstStartCouldNotSeeIt() {
        // The settings migration runs on the direct-boot start, where credential storage and the
        // old database are not visible yet. The database appears once the phone is unlocked.
        ZhuyinMigration.migrate(context)
        assertTrue(prefs.getBoolean(ZhuyinMigration.PREF_MIGRATED, false))
        // The old database was created by the old engine, with its learning still in it.
        oldDatabase.writeLegacyDatabase("你")
        assertTrue(oldDatabase.isFile)

        val engine = ZhuyinEngine.get(context)
        try {
            assertEquals(listOf("你"), engine.store!!.getLearnedCandidates(listOf("ㄋㄧˇ")))
        } finally {
            ZhuyinEngine.resetForTesting()
        }

        assertFalse(oldDatabase.exists())
        assertEquals("你", SqliteUserDictionaryStore(context, ZhuyinMigration.NEW_DATABASE).use {
            it.getLearnedCandidates(listOf("ㄋㄧˇ")).single()
        })
    }

    @Test
    fun migrationRunsOnlyOnce() {
        oldDatabase.writeDatabase("learned")
        ZhuyinMigration.migrate(context)
        assertEquals("learned", newDatabase.readText())

        oldDatabase.writeDatabase("later")
        ZhuyinMigration.migrate(context)

        assertTrue(oldDatabase.exists())
        assertEquals("later", oldDatabase.readText())
        assertEquals("learned", newDatabase.readText())
    }
}
