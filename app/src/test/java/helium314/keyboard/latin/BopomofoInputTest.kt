// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.os.Looper
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.latin.common.LocaleUtils.constructLocale
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.mainLayoutNameOrQwerty
import helium314.keyboard.latin.utils.prefs
import org.junit.runner.RunWith
import org.junit.After
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowLocaleManagerCompat::class,
    ShadowInputMethodManager2::class,
    ShadowInputMethodService::class,
    ShadowKeyboardSwitcher::class,
    ShadowHandler::class,
    ShadowFacilitator2::class,
])
class BopomofoInputTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)

    @After fun reset() {
        ShadowInputMethodService.reset()
        latinIME.prefs().edit { clear() }
        SubtypeSettings.reloadEnabledSubtypes(latinIME)
    }

    @Test fun typesZhuyinCharactersLiterally() {
        val subtype = SubtypeSettings.getResourceSubtypesForLocale("zh-TW".constructLocale())
            .first { it.mainLayoutNameOrQwerty() == "bopomofo" }
        ShadowInputMethodService.reset()
        val editorInfo = EditorInfo()
        latinIME.mHandler.onStartInput(editorInfo, false)
        latinIME.mHandler.onStartInputView(editorInfo, false)
        shadowOf(Looper.getMainLooper()).idle()
        latinIME.switchToSubtype(subtype)
        shadowOf(Looper.getMainLooper()).idle()

        val input = "ㄅㄆㄇㄈㄉㄊㄋㄌㄍㄎㄏㄐㄑㄒㄓㄔㄕㄖㄗㄘㄙ，ㄧㄨㄩㄚㄛㄜㄝㄞㄟㄠㄡㄢㄣㄤㄥㄦˇˋˊ˙"
        input.codePoints().forEach { codePoint ->
            latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(codePoint))
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertEquals(input, ShadowInputMethodService.text)
        assertEquals(input, ShadowInputMethodService.textBeforeCursor)
        val suggestions = latinIME.mInputLogic.mSuggestedWords
        assertEquals(0, suggestions.size)
        assertFalse(suggestions.willAutoCorrect)
    }
}
