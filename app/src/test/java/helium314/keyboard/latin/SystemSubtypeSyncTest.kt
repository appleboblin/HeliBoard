// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.app.KeyguardManager
import android.view.inputmethod.EditorInfo
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.latin.common.LocaleUtils.constructLocale
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsSubtype
import helium314.keyboard.latin.utils.SubtypeLocaleUtils.displayName
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.SystemSubtypeSync
import helium314.keyboard.latin.utils.mainLayoutNameOrQwerty
import helium314.keyboard.latin.utils.prefs
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Locale
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Checks that [SystemSubtypeSync] hands Android the same subtypes HeliBoard uses, so that Android's
 * switcher callback can compare equal to them and the existing switching code behaves as before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowInputMethodManager2::class, ShadowInputMethodService::class])
class SystemSubtypeSyncTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val shadow = shadowOf(RichInputMethodManager.getInstance().inputMethodManager)
        as ShadowInputMethodManager2
    private val en = SubtypeSettings.getResourceSubtypesForLocale(Locale.US).first()
    private val bopomofo = SubtypeSettings.getResourceSubtypesForLocale("zh-TW".constructLocale())
        .first { it.mainLayoutNameOrQwerty() == "bopomofo" }

    @BeforeTest
    fun startWithoutEnabledSubtypes() {
        latinIME.prefs().edit()
            .putString(Settings.PREF_ENABLED_SUBTYPES, "")
            .putString(Settings.PREF_ADDITIONAL_SUBTYPES, "")
            .apply()
        SubtypeSettings.reloadEnabledSubtypes(latinIME)
        shadow.clearSubtypeRecordings()
    }

    @Test
    fun syncRegistersEnabledSubtypesAndTheirHashCodes() {
        SubtypeSettings.addEnabledSubtype(latinIME.prefs(), en)
        SubtypeSettings.addEnabledSubtype(latinIME.prefs(), bopomofo)
        shadow.clearSubtypeRecordings()

        SystemSubtypeSync.sync()

        val registered = shadow.additionalSubtypes
        val enabled = shadow.explicitHashCodes
        assertEquals(RichInputMethodManager.getInstance().inputMethodInfoOfThisIme.id, registered?.first)
        assertEquals(listOf(en, bopomofo), registered?.second) // HeliBoard's order
        assertEquals(listOf(en.hashCode(), bopomofo.hashCode()), enabled?.second)
        assertEquals(registered?.first, enabled?.first)
    }

    @Test
    fun bopomofoIsListedInAndroidAsItsSpaceBarName() {
        SubtypeSettings.addEnabledSubtype(latinIME.prefs(), en)
        SubtypeSettings.addEnabledSubtype(latinIME.prefs(), bopomofo)
        shadow.clearSubtypeRecordings()

        SystemSubtypeSync.sync()

        val (enForAndroid, bopomofoForAndroid) = shadow.additionalSubtypes!!.second
        assertSame(en, enForAndroid) // other languages go to Android unchanged
        assertEquals("繁體注音", bopomofoForAndroid.nameOverride.toString())
        assertEquals(0, bopomofoForAndroid.nameResId) // Android only shows the override without one
        // same identity, so Android's switcher callback still matches HeliBoard's subtype
        assertEquals(bopomofo.hashCode(), bopomofoForAndroid.hashCode())
        assertEquals(bopomofo, bopomofoForAndroid)
        assertEquals(bopomofo.extraValue, bopomofoForAndroid.extraValue)
        assertEquals(bopomofo.languageTag, bopomofoForAndroid.languageTag)
    }

    @Test
    fun switchingFromAndroidKeepsHeliBoardsOwnSubtype() {
        SubtypeSettings.addEnabledSubtype(latinIME.prefs(), en)
        SubtypeSettings.addEnabledSubtype(latinIME.prefs(), bopomofo)
        latinIME.switchToSubtype(en)

        // Android's switcher button hands back the renamed copy
        latinIME.onCurrentInputMethodSubtypeChanged(SystemSubtypeSync.forAndroid(bopomofo))

        val current = RichInputMethodManager.getInstance().currentSubtype.rawSubtype
        assertSame(bopomofo, current)
        // the copy has no name resource; keeping it would cache a fallback name under the shared ID
        assertEquals("Chinese, Traditional - Zhuyin", current.displayName())
        assertEquals("Chinese, Traditional - Zhuyin", bopomofo.displayName())
    }

    @Test
    fun syncLeavesOutTheLockScreenFallbackSubtype() {
        // A process started while the lock screen is showing adds a fallback subtype for HeliBoard's
        // own switching. Android's list must not get it, or it stays there after the first unlock.
        shadowOf(latinIME.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(true)
        Settings.getInstance().loadSettings(
            latinIME,
            Locale.US,
            InputAttributes(EditorInfo(), false, latinIME.packageName)
        )
        assertTrue(Settings.getValues().mIsLocked)
        SubtypeSettings.addEnabledSubtype(latinIME.prefs(), en)
        shadow.clearSubtypeRecordings()
        val fallback = SettingsSubtype.fallbackSubtype.toAdditionalSubtype()
        assertTrue(fallback in SubtypeSettings.getEnabledSubtypes()) // the lock screen path is active

        SystemSubtypeSync.sync()

        assertTrue(fallback !in shadow.additionalSubtypes?.second.orEmpty())
        assertTrue(fallback.hashCode() !in shadow.explicitHashCodes?.second.orEmpty())
        assertEquals(listOf(en), shadow.additionalSubtypes?.second)
        assertEquals(listOf(en.hashCode()), shadow.explicitHashCodes?.second)
    }

    @Test
    fun syncWithNothingEnabledPassesAnEmptyList() {
        SystemSubtypeSync.sync()

        assertEquals(emptyList(), shadow.additionalSubtypes?.second)
        assertEquals(emptyList(), shadow.explicitHashCodes?.second)
    }

    @Test
    @Config(sdk = [33], shadows = [ShadowInputMethodManager2::class])
    fun syncDoesNothingBelowAndroid14() {
        SubtypeSettings.addEnabledSubtype(latinIME.prefs(), en)
        shadow.clearSubtypeRecordings()

        SystemSubtypeSync.sync()

        assertNull(shadow.additionalSubtypes)
        assertNull(shadow.explicitHashCodes)
    }

    @Test
    fun addingALanguageSyncsWithSystem() {
        SubtypeSettings.addEnabledSubtype(latinIME.prefs(), en)

        assertEquals(listOf(en), shadow.additionalSubtypes?.second)
        assertEquals(listOf(en.hashCode()), shadow.explicitHashCodes?.second)
    }

    @Test
    fun removingALanguageSyncsWithSystem() {
        SubtypeSettings.addEnabledSubtype(latinIME.prefs(), en)
        SubtypeSettings.addEnabledSubtype(latinIME.prefs(), bopomofo)
        shadow.clearSubtypeRecordings()

        val removed = SubtypeSettings.removeEnabledSubtype(latinIME, bopomofo)

        assertTrue(removed)
        assertEquals(listOf(en), shadow.additionalSubtypes?.second)
        assertEquals(listOf(en.hashCode()), shadow.explicitHashCodes?.second)
    }

    @Test
    fun reloadingEnabledSubtypesSyncsWithSystem() {
        SubtypeSettings.addEnabledSubtype(latinIME.prefs(), en)
        SubtypeSettings.addEnabledSubtype(latinIME.prefs(), bopomofo)
        shadow.clearSubtypeRecordings()

        SubtypeSettings.reloadEnabledSubtypes(latinIME)

        assertEquals(listOf(en, bopomofo), shadow.additionalSubtypes?.second)
        assertEquals(listOf(en.hashCode(), bopomofo.hashCode()), shadow.explicitHashCodes?.second)
    }
}
