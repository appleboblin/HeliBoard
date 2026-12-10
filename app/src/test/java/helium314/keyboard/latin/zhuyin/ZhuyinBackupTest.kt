// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.event.Event
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestedWords
import helium314.keyboard.latin.suggestions.SuggestionStripViewAccessor
import helium314.keyboard.latin.utils.ZhuyinMigration
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.protectedPrefs
import io.github.appleboblin.zhuyin.android.SqliteUserDictionaryStore
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The Zhuyin word list goes into HeliBoard's Settings backup and comes back on
 * restore; the learning database stays out, also from Android's own backup.
 */
@RunWith(RobolectricTestRunner::class)
class ZhuyinBackupTest {
    private companion object {
        const val RESTORED_WORD = "你你你"
        val LEARNING_FILES = listOf(
            SqliteUserDictionaryStore.LEARNING_DATABASE_NAME,
            SqliteUserDictionaryStore.LEARNING_DATABASE_NAME + "-wal",
            SqliteUserDictionaryStore.LEARNING_DATABASE_NAME + "-shm",
            SqliteUserDictionaryStore.LEARNING_DATABASE_NAME + "-journal",
        )
    }

    private class RecordingStrip : SuggestionStripViewAccessor {
        var suggestions: SuggestedWords = SuggestedWords.emptyInstance
            private set

        val words: List<String> get() = suggestions.map { it.word }

        override fun setNeutralSuggestionStrip() {
            suggestions = SuggestedWords.emptyInstance
        }

        override fun setSuggestions(suggestedWords: SuggestedWords) {
            suggestions = suggestedWords
        }

        override fun showSuggestionStrip() {}
    }

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val wordListDatabase get() = context.getDatabasePath(ZhuyinMigration.NEW_DATABASE)
    private val learningDatabase
        get() = context.getDatabasePath(SqliteUserDictionaryStore.LEARNING_DATABASE_NAME)

    @Before
    fun setUp() {
        ZhuyinEngine.resetForTesting()
        context.prefs().edit().clear().commit()
        context.protectedPrefs().edit().clear().commit()
        deleteDatabases()
        Settings.init(context)
        Settings.getInstance().loadSettings(context)
        AccessibilityUtils.init(context)
    }

    @After
    fun tearDown() {
        ZhuyinEngine.resetForTesting()
        context.prefs().edit().clear().commit()
        context.protectedPrefs().edit().clear().commit()
        deleteDatabases()
    }

    private fun deleteDatabases() {
        context.deleteDatabase(ZhuyinMigration.NEW_DATABASE)
        context.deleteDatabase(SqliteUserDictionaryStore.LEARNING_DATABASE_NAME)
        context.deleteDatabase(ZhuyinMigration.NEW_DATABASE + "_restored")
        context.deleteDatabase(ZhuyinMigration.NEW_DATABASE + "_old")
    }

    private fun backupZip(): ByteArray = ByteArrayOutputStream().use { output ->
        ZipOutputStream(output).use { zip ->
            ZhuyinBackup.addToBackup(context, zip)
        }
        output.toByteArray()
    }

    private fun zipEntries(zipBytes: ByteArray): List<String> {
        val entries = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entries.add(entry.name)
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return entries
    }

    /** Feeds the entries to [ZhuyinBackup] like the settings restore does. */
    private fun restoreWordList(zipBytes: ByteArray): Boolean {
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (ZhuyinBackup.restoreEntry(context, entry.name, zip)) return true
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return false
    }

    @Test
    fun aSettingsBackupHoldsTheWordListAndNotTheLearning() {
        SqliteUserDictionaryStore(context, ZhuyinMigration.NEW_DATABASE).use { store ->
            store.addEntry("ㄋㄧˇ", RESTORED_WORD)
            store.recordSelection("ㄋㄧˇ", RESTORED_WORD)
        }
        assertTrue(wordListDatabase.isFile)
        assertTrue(learningDatabase.isFile)

        val entries = zipEntries(backupZip())

        assertTrue(
            ZhuyinMigration.NEW_DATABASE in entries,
            "the settings backup should hold ${ZhuyinMigration.NEW_DATABASE}: $entries"
        )
        LEARNING_FILES.forEach { name ->
            assertFalse(name in entries, "the settings backup must not hold $name: $entries")
        }
    }

    @Test
    fun aRestoreReplacesTheWordListAndTheKeyboardOffersTheRestoredWords() {
        val engine = ZhuyinEngine.get(context)
        engine.store!!.addEntry("ㄋㄧˇ", RESTORED_WORD)
        val field = InMemoryZhuyinField()
        val strip = RecordingStrip()
        val controller = ZhuyinController({ engine }, field, strip)
        controller.onFieldStarted(true, Settings.getValues())
        val backup = backupZip()

        val entry = engine.store!!.allEntries().single { it.word == RESTORED_WORD }
        engine.store!!.deleteEntry(entry)
        assertFalse(RESTORED_WORD in engine.store!!.getCandidates("ㄋㄧˇ"))

        assertTrue(restoreWordList(backup), "the backup should hold the word list")

        // The store the running engine hands out is the restored one.
        assertTrue(
            RESTORED_WORD in engine.store!!.getCandidates("ㄋㄧˇ"),
            "the reopened store should see the restored word"
        )

        // Returning to the field picks up the store the restore opened.
        controller.onFieldRestarted(false)
        "ㄋㄧˇ".forEach { symbol ->
            controller.handleCodeInput(Event.createEventForCodePointFromUnknownSource(symbol.code))
        }
        assertTrue(
            RESTORED_WORD in strip.words,
            "the strip should offer the restored word: ${strip.words}"
        )
    }

    @Test
    fun theBackupRulesExcludeTheLearningDatabase() {
        val backupRules = xmlResource("backup_rules")
        val dataExtractionRules = xmlResource("data_extraction_rules")

        val backup = parseRules(backupRules)
        assertTrue(backup.includes.isEmpty(), "everything else must stay backed up")
        assertLearningExcluded(backup, "backup_rules")

        val extraction = parseRules(dataExtractionRules)
        assertTrue(extraction.includes.isEmpty(), "everything else must stay backed up")
        assertTrue("cloud-backup" in extraction.sections, "cloud backup needs its own rules")
        assertTrue("device-transfer" in extraction.sections, "device transfer needs its own rules")
        assertLearningExcluded(extraction, "data_extraction_rules")

        // Robolectric does not carry dataExtractionRulesRes, but it does check the
        // older attribute, which the same manifest entry sits next to.
        val applicationInfo = context.packageManager.getApplicationInfo(
            context.packageName,
            PackageManager.GET_META_DATA
        )
        assertTrue(
            applicationInfo.intField("fullBackupContent") == backupRules,
            "the manifest must point Android's backup at backup_rules"
        )
    }

    private fun ApplicationInfo.intField(name: String): Int =
        ApplicationInfo::class.java.getField(name).getInt(this)

    private fun xmlResource(name: String): Int {
        val id = context.resources.getIdentifier(name, "xml", context.packageName)
        assertTrue(id != 0, "missing res/xml/$name.xml")
        return id
    }

    private data class Rules(
        val excludes: Set<Pair<String, String>>,
        val includes: List<Pair<String, String>>,
        val sections: Set<String>,
    )

    private fun parseRules(resource: Int): Rules {
        val excludes = mutableSetOf<Pair<String, String>>()
        val includes = mutableListOf<Pair<String, String>>()
        val sections = mutableSetOf<String>()
        val parser = context.resources.getXml(resource)
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                val domain = parser.getAttributeValue(null, "domain")
                val path = parser.getAttributeValue(null, "path")
                when (parser.name) {
                    "cloud-backup", "device-transfer" -> sections.add(parser.name)
                    "exclude" -> if (domain != null && path != null) excludes.add(domain to path)
                    "include" -> if (domain != null && path != null) includes.add(domain to path)
                }
            }
            event = parser.next()
        }
        return Rules(excludes, includes, sections)
    }

    private fun assertLearningExcluded(rules: Rules, file: String) {
        assertTrue(
            ("database" to SqliteUserDictionaryStore.LEARNING_DATABASE_NAME) in rules.excludes,
            "$file must exclude the learning database from credential storage: ${rules.excludes}"
        )
        assertTrue(
            ("device_database" to SqliteUserDictionaryStore.LEARNING_DATABASE_NAME) in rules.excludes,
            "$file must exclude the learning database from device storage: ${rules.excludes}"
        )
        assertFalse(
            rules.excludes.any { it.second == ZhuyinMigration.NEW_DATABASE },
            "$file must keep the word list database: ${rules.excludes}"
        )
    }
}
