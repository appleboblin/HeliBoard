// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.latin.utils.ZhuyinMigration
import helium314.keyboard.latin.zhuyin.ZhuyinEngine
import io.github.appleboblin.zhuyin.android.SqliteUserDictionaryStore
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * Turning "Personalized suggestions" off clears Zhuyin learning on every settings
 * load, also for users who never type Zhuyin, so it must not load the 12 MB lexicon.
 */
@RunWith(RobolectricTestRunner::class)
class ZhuyinEngineClearLearningTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val oldDatabase get() = context.getDatabasePath(ZhuyinMigration.OLD_DATABASE)
    private val newDatabase get() = context.getDatabasePath(ZhuyinMigration.NEW_DATABASE)

    @Before
    fun clearState() {
        ZhuyinEngine.resetForTesting()
        context.deleteDatabase(ZhuyinMigration.OLD_DATABASE)
        context.deleteDatabase(ZhuyinMigration.NEW_DATABASE)
    }

    @After
    fun removeDatabase() {
        ZhuyinEngine.resetForTesting()
        context.deleteDatabase(ZhuyinMigration.OLD_DATABASE)
        context.deleteDatabase(ZhuyinMigration.NEW_DATABASE)
    }

    @Test
    fun clearingLearningWithoutALoadedEngineDoesNotLoadTheLexicon() {
        SqliteUserDictionaryStore(context, ZhuyinMigration.NEW_DATABASE).use { store ->
            store.addEntry("ㄋㄧˇ", "你")
            store.recordSelection("ㄋㄧˇ", "妳")
        }

        ZhuyinEngine.clearLearning(context)

        assertNull(ZhuyinEngine.loadedEngineForTesting())
        SqliteUserDictionaryStore(context, ZhuyinMigration.NEW_DATABASE).use { store ->
            assertEquals(0, store.learningEntryCount())
            assertEquals(listOf("你"), store.allEntries().map { it.word })
        }
    }

    @Test
    fun clearingLearningWithNoDatabaseDoesNotCreateOne() {
        ZhuyinEngine.clearLearning(context)

        assertNull(ZhuyinEngine.loadedEngineForTesting())
        assertFalse(newDatabase.exists())
        assertFalse(oldDatabase.exists())
    }
}
