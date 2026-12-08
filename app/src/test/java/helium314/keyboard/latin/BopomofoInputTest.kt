// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.bopomofo.BopomofoEngine
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.LocaleUtils.constructLocale
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.mainLayoutNameOrQwerty
import helium314.keyboard.latin.utils.prefs
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The Bopomofo path from a key event through the controller, the bundled
 * dictionary and the field. Uses the data assets, so it also covers the
 * asset extraction and memory-mapped dictionary.
 */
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
    private val bopomofoSubtype = SubtypeSettings
        .getResourceSubtypesForLocale("zh-TW".constructLocale())
        .first { it.mainLayoutNameOrQwerty() == "bopomofo" }

    private val text get() = ShadowInputMethodService.text
    private val composingText get() = ShadowInputMethodService.composingText
    private val cursor get() = ShadowInputMethodService.cursor
    private val suggestions get() = latinIME.mInputLogic.mSuggestedWords

    @Before fun useTheRealEngine() {
        BopomofoEngine.instanceForTesting = null
    }

    @After fun reset() {
        ShadowInputMethodService.reset()
        latinIME.prefs().edit { clear() }
        SubtypeSettings.reloadEnabledSubtypes(latinIME)
    }

    private fun startBopomofo() {
        ShadowInputMethodService.reset()
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        latinIME.mHandler.onStartInput(editorInfo, false)
        latinIME.mHandler.onStartInputView(editorInfo, false)
        shadowOf(Looper.getMainLooper()).idle()
        latinIME.switchToSubtype(bopomofoSubtype)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun type(reading: String) {
        reading.forEach { symbol ->
            latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(symbol.code))
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun codePoint(codePoint: Int) {
        latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(codePoint))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun delete() {
        latinIME.onEvent(
            Event.createSoftwareKeypressEvent(
                Event.NOT_A_CODE_POINT,
                KeyCode.DELETE,
                0,
                Constants.NOT_A_COORDINATE,
                Constants.NOT_A_COORDINATE,
                false
            )
        )
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun pickFirstCandidate() {
        val info = suggestions.getInfo(0)
        latinIME.pickSuggestionManually(info)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun typesReadingAndCommitsTheFirstCandidate() {
        startBopomofo()

        type("ㄋㄧˇ")

        assertEquals("ㄋㄧˇ", text)
        assertEquals("ㄋㄧˇ", composingText)
        assertEquals(3, cursor)
        assertTrue(suggestions.size > 0)
        assertEquals("你", suggestions.getWord(0))
        assertFalse(suggestions.willAutoCorrect)

        pickFirstCandidate()

        assertEquals("你", text)
        assertEquals("", composingText)
        assertEquals(1, cursor)
    }

    @Test fun spaceAddsTheFirstToneAndShowsCandidates() {
        startBopomofo()

        type("ㄅㄚ")
        codePoint(Constants.CODE_SPACE)

        assertEquals("ㄅㄚˉ", text)
        assertEquals("ㄅㄚˉ", composingText)
        assertEquals("八", suggestions.getWord(0))

        pickFirstCandidate()

        assertEquals("八", text)
        assertEquals("", composingText)
    }

    @Test fun enterCommitsTheRawReading() {
        startBopomofo()

        type("ㄅㄚ")
        codePoint(Constants.CODE_ENTER)

        assertEquals("ㄅㄚ", text)
        assertEquals("", composingText)
        assertEquals(2, cursor)
    }

    @Test fun backspaceEditsTheReading() {
        startBopomofo()

        type("ㄋㄧˇ")
        delete()

        assertEquals("ㄋㄧ", text)
        assertEquals("ㄋㄧ", composingText)
        assertEquals(2, cursor)

        type("ˇ")
        assertEquals("ㄋㄧˇ", text)
        assertEquals("你", suggestions.getWord(0))
    }

    @Test fun aLoneToneIsIgnored() {
        startBopomofo()

        type("ˇ")

        assertEquals("", text)
        assertEquals("", composingText)
        assertEquals(0, suggestions.size)
    }

    @Test fun englishStillWorks() {
        startBopomofo()
        val english = SubtypeSettings.getResourceSubtypesForLocale("en-US".constructLocale())
            .first { it.mainLayoutNameOrQwerty() == "qwerty" }
        latinIME.switchToSubtype(english)
        shadowOf(Looper.getMainLooper()).idle()

        type("hello")

        assertEquals("hello", text)
        assertEquals("hello", composingText)
    }
}
