// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.latin.common.Constants.Separators
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.ZhuyinMigration
import helium314.keyboard.latin.utils.mainLayoutNameOrQwerty
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.preferences.upgradeRestoredSettings
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Restoring a settings backup that was made before the Bopomofo-to-Zhuyin rename. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowInputMethodManager2::class])
class BackupRestoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.prefs()

    private val oldLayouts = "KeyboardLayoutSet=MAIN:bopomofo|SYMBOLS:bopomofo_symbols" +
        "|MORE_SYMBOLS:bopomofo_symbols_shift|FUNCTIONAL:functional_keys_bopomofo"
    private val oldSubtype = "zh-TW${Separators.SET}$oldLayouts,BuiltInNumberRow,NoShiftKey," +
        "PopupOrder=layout:true,HintOrder=layout:true,EmojiCapable"

    @Before
    fun clearState() {
        prefs.edit().clear().commit()
        SubtypeSettings.reloadEnabledSubtypes(context)
    }

    @After
    fun reset() {
        prefs.edit().clear().commit()
        SubtypeSettings.reloadEnabledSubtypes(context)
    }

    @Test
    fun restoredPreRenameSettingsReadZhuyinBeforeTheNextStart() {
        // What a restore leaves behind: the backup's old layout names, and no migration flag.
        prefs.edit {
            putString(Settings.PREF_ENABLED_SUBTYPES, oldSubtype)
            putString(Settings.PREF_SELECTED_SUBTYPE, oldSubtype)
        }
        assertFalse(prefs.getBoolean(ZhuyinMigration.PREF_MIGRATED, false))

        // The restore flow runs this before it reloads the subtypes.
        upgradeRestoredSettings(context)
        SubtypeSettings.reloadEnabledSubtypes(context)

        val enabled = SubtypeSettings.getEnabledSubtypesWithoutLockFallback()
        assertEquals(1, enabled.size)
        assertEquals("zhuyin", enabled.single().mainLayoutNameOrQwerty())
        assertEquals("zhuyin", SubtypeSettings.getSelectedSubtype(prefs).mainLayoutNameOrQwerty())
    }
}
