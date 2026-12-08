// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard

import android.animation.ValueAnimator
import android.app.Activity
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.MainKeyboardView
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.LanguageOnSpacebarUtils
import helium314.keyboard.latin.utils.prefs
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The fork's space-bar fade: the language name fades out fully, also with Android's animations off. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowInputMethodService::class, ShadowLooper::class])
class SpaceBarLanguageFadeTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val keyboardSwitcher = KeyboardSwitcher.getInstance()

    init {
        val inputView = keyboardSwitcher.onCreateInputView(latinIME, true)
        // attached to a window, as on the phone: a detached view holds posted callbacks until it's attached
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(inputView)
        keyboardSwitcher.reloadMainKeyboard()
    }

    @After fun reset() {
        setAnimatorDurationScale(1f)
        latinIME.prefs().edit { remove(Settings.PREF_SPACE_BAR_TEXT) }
    }

    // ValueAnimator.setDurationScale is hidden; it is what Android's "animator duration scale" sets
    private fun setAnimatorDurationScale(scale: Float) {
        ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, scale)
    }

    private val view get() = keyboardSwitcher.mainKeyboardView!!

    private fun intField(name: String): Int =
        MainKeyboardView::class.java.getDeclaredField(name).apply { isAccessible = true }.getInt(view)

    private val alpha get() = intField("mLanguageOnSpacebarAnimAlpha")

    private fun switchLanguage() {
        ShadowLooper.idleMainLooper() // let earlier keyboard loads settle first
        view.startDisplayLanguageOnSpacebar(true, LanguageOnSpacebarUtils.FORMAT_TYPE_FULL_LOCALE, true)
    }

    private fun setSpaceBarText(text: String) {
        latinIME.prefs().edit { putString(Settings.PREF_SPACE_BAR_TEXT, text) }
        Settings.getInstance().loadSettings(latinIME, Locale.US, InputAttributes(EditorInfo(), false, latinIME.packageName))
    }

    @Test fun languageNameFadesOutFully() {
        switchLanguage()
        assertEquals(255, alpha)
        ShadowLooper.idleMainLooper(2000, TimeUnit.MILLISECONDS)
        assertEquals(0, alpha)
    }

    @Test fun languageNameFadesByHandWithAnimationsOff() {
        setAnimatorDurationScale(0f)
        switchLanguage()
        assertEquals(255, alpha) // shown, not jumped to the end
        ShadowLooper.idleMainLooper(1000, TimeUnit.MILLISECONDS)
        assertEquals(255, alpha) // still shown before the 1.2 s delay
        // Robolectric runs the per-frame fade steps back to back, so only the end state is checked
        // here; the fade itself was checked on the phone.
        ShadowLooper.idleMainLooper(1000, TimeUnit.MILLISECONDS)
        assertEquals(0, alpha)
    }

    @Test fun customSpaceBarTextStaysReadable() {
        setSpaceBarText("hello")
        val dimmed = intField("mLanguageOnSpacebarFinalAlpha")
        assertTrue(dimmed > 0)
        switchLanguage()
        ShadowLooper.idleMainLooper(2000, TimeUnit.MILLISECONDS)
        assertEquals(dimmed, alpha)
        // a later keyboard reload without a language switch keeps it readable too
        view.startDisplayLanguageOnSpacebar(false, LanguageOnSpacebarUtils.FORMAT_TYPE_FULL_LOCALE, true)
        assertEquals(dimmed, alpha)
    }
}
