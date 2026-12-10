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
import helium314.keyboard.latin.zhuyin.ZhuyinEngine
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.LocaleUtils.constructLocale
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.inputlogic.InputLogic
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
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
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The Zhuyin path from a key event through the controller, the bundled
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
class ZhuyinInputTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val zhuyinSubtype = SubtypeSettings
        .getResourceSubtypesForLocale("zh-TW".constructLocale())
        .first { it.mainLayoutNameOrQwerty() == "zhuyin" }

    private val text get() = ShadowInputMethodService.text
    private val composingText get() = ShadowInputMethodService.composingText
    private val cursor get() = ShadowInputMethodService.cursor
    private val suggestions get() = latinIME.mInputLogic.mSuggestedWords
    private val composerReader = InputLogic::class.java.getDeclaredField("mWordComposer").apply { isAccessible = true }
    private val composer get() = composerReader.get(latinIME.mInputLogic) as WordComposer

    @Before fun useTheRealEngine() {
        ZhuyinEngine.instanceForTesting = null
    }

    @After fun reset() {
        ShadowInputMethodService.reset()
        latinIME.prefs().edit { clear() }
        SubtypeSettings.reloadEnabledSubtypes(latinIME)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun startZhuyin(inputType: Int = InputType.TYPE_CLASS_TEXT) {
        ShadowInputMethodService.reset()
        startInput(inputType = inputType)
        latinIME.switchToSubtype(zhuyinSubtype)
        idle()
    }

    private fun startInput(
        initialSelection: Int = 0,
        inputType: Int = InputType.TYPE_CLASS_TEXT
    ) {
        ShadowInputMethodService.currentInputType = inputType
        val editorInfo = EditorInfo().apply {
            this.inputType = inputType
            initialSelStart = initialSelection
            initialSelEnd = initialSelection
        }
        latinIME.mHandler.onStartInput(editorInfo, false)
        latinIME.mHandler.onStartInputView(editorInfo, false)
        idle()
    }

    private fun startEnglish() {
        ShadowInputMethodService.reset()
        startInput()
        val english = SubtypeSettings.getResourceSubtypesForLocale("en-US".constructLocale())
            .first { it.mainLayoutNameOrQwerty() == "qwerty" }
        latinIME.switchToSubtype(english)
        idle()
    }

    /** Taps a strip suggestion through the English path, as the review steps do. */
    private fun pickSuggestion(word: String) {
        latinIME.pickSuggestionManually(
            SuggestedWordInfo(word, "", 0, 0, Dictionary.PhonyDictionary("null"), 0, 0)
        )
        idle()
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
        startZhuyin()

        type("ㄋㄧˇ")

        // The field holds nothing while composing; the reading is in the keyboard's box.
        assertEquals("", text)
        assertEquals("", composingText)
        assertEquals(0, cursor)
        assertTrue(suggestions.size > 0)
        assertEquals("你", suggestions.getWord(0))
        assertFalse(suggestions.willAutoCorrect)

        pickFirstCandidate()

        assertEquals("你", text)
        assertEquals("", composingText)
        assertEquals(1, cursor)
    }

    @Test fun spaceAddsTheFirstToneAndShowsCandidates() {
        startZhuyin()

        type("ㄅㄚ")
        codePoint(Constants.CODE_SPACE)

        assertEquals("", text)
        assertEquals("", composingText)
        assertEquals("八", suggestions.getWord(0))

        pickFirstCandidate()

        assertEquals("八", text)
        assertEquals("", composingText)
    }

    @Test fun enterConvertsTheReading() {
        startZhuyin()

        type("ㄅㄚ")
        codePoint(Constants.CODE_ENTER)

        assertEquals("把", text)
        assertEquals("", composingText)
        assertEquals(1, cursor)
    }

    @Test fun backspaceEditsTheReading() {
        startZhuyin()

        type("ㄋㄧˇ")
        delete()

        assertEquals("", text)
        assertEquals("", composingText)
        assertEquals(0, cursor)

        type("ˇ")
        assertEquals("", text)
        assertEquals("你", suggestions.getWord(0))
    }

    @Test fun aLoneToneIsIgnored() {
        startZhuyin()

        type("ˇ")

        assertEquals("", text)
        assertEquals("", composingText)
        assertEquals(0, suggestions.size)
    }

    @Test fun switchingIntoZhuyinKeepsAnEnglishWordTouchingTheCursor() {
        startEnglish()
        type("she")
        assertEquals("she", composingText)
        pickSuggestion("she")
        assertEquals("she", text)
        assertEquals("", composingText)
        assertEquals(3, cursor)

        latinIME.switchToSubtype(zhuyinSubtype)
        idle()

        // The dictionary load after the switch posts resumed suggestions. This
        // is that callback: it used to put a composing region on "she".
        latinIME.mInputLogic.restartSuggestionsOnWordTouchedByCursor(latinIME.mSettings.getCurrent())

        assertEquals("she", text)
        // The word must not be composing: the old path put a span on it here.
        assertEquals("", composingText)

        type("ㄋㄧˇ")

        assertEquals("she", text)
        assertEquals("", composingText)
        assertEquals(3, cursor)

        pickFirstCandidate()

        assertEquals("she你", text)
        assertEquals("", composingText)
        assertEquals(4, cursor)
    }

    @Test fun openingAFieldAfterAWordWithZhuyinActiveKeepsTheWord() {
        ShadowInputMethodService.reset()
        ShadowInputMethodService.text = "she"
        ShadowInputMethodService.selectionStart = 3
        ShadowInputMethodService.selectionEnd = 3

        startInput(initialSelection = 3)
        latinIME.switchToSubtype(zhuyinSubtype)
        idle()

        // Opening a field with the cursor after a word posts resumed
        // suggestions. This is that callback.
        latinIME.mInputLogic.restartSuggestionsOnWordTouchedByCursor(latinIME.mSettings.getCurrent())

        assertEquals("she", text)
        // The word must not be composing: the old path put a span on it here.
        assertEquals("", composingText)

        type("ㄋㄧˇ")

        assertEquals("she", text)
        assertEquals("", composingText)
        assertEquals(3, cursor)

        pickFirstCandidate()

        assertEquals("she你", text)
        assertEquals("", composingText)
        assertEquals(4, cursor)
    }

    @Test fun aLatinWordBeforeAReadingIsNotTypedAgain() {
        startZhuyin()

        type("he")
        assertEquals("he", composingText)

        type("ㄋ")
        codePoint(Constants.CODE_ENTER)
        type("l")

        assertEquals("he哪l", text)
    }

    @Test fun aSeparatorAfterAReadingCommitsTheLatinWordOnce() {
        startZhuyin()

        type("q")
        type("ㄋ")
        // A separator now commits the highlighted candidate, as Enter does.
        val highlighted = suggestions.getWord(suggestions.selectedIndex)
        type("，")

        assertEquals("q$highlighted，", text)
        assertEquals("", composingText)
    }

    @Test fun punctuationCommitsTheHighlightedProvisionalCandidate() {
        startZhuyin()

        type("ㄅ")
        // ㄅ is only a prefix of longer readings, so its highlighted candidate is
        // provisional and must still be what a literal commits.
        val highlighted = suggestions.getWord(suggestions.selectedIndex)
        assertTrue(highlighted.isNotEmpty())
        assertNotEquals("ㄅ", highlighted)

        type("，")

        assertEquals("$highlighted，", text)
        assertEquals("", composingText)
        assertEquals(highlighted.length + 1, cursor)
    }

    @Test fun theLatinWordBeforeAReadingIsNotAutocorrected() {
        startZhuyin(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)

        type("teh")
        type("ㄋ")
        codePoint(Constants.CODE_ENTER)

        assertEquals("teh哪", text)
        assertEquals("", composingText)

        // A separator applies a pending autocorrection to any Latin word still in
        // the tracker. The stale "teh" must be gone, so "the" never appears.
        composer.setAutoCorrection(
            SuggestedWordInfo("the", "", 0, 0, Dictionary.PhonyDictionary("null"), 0, 0)
        )
        codePoint(Constants.CODE_SPACE)
        assertEquals("teh哪 ", text)
    }

    @Test fun backspaceAfterTheLatinWordAndReadingDeletesOnlyTheLastLetter() {
        startZhuyin()

        type("he")
        type("ㄋ")
        codePoint(Constants.CODE_ENTER)
        type("l")
        delete()

        assertEquals("he哪", text)
        assertEquals("", composingText)
        assertEquals(3, cursor)
    }

    @Test fun englishStillWorks() {
        startZhuyin()
        val english = SubtypeSettings.getResourceSubtypesForLocale("en-US".constructLocale())
            .first { it.mainLayoutNameOrQwerty() == "qwerty" }
        latinIME.switchToSubtype(english)
        shadowOf(Looper.getMainLooper()).idle()

        type("hello")

        assertEquals("hello", text)
        assertEquals("hello", composingText)
    }

    @Test fun pickingPartOfTheReadingThenTheRestLeavesTheCursorAtTheEnd() {
        startZhuyin()

        type("ㄓㄜˋㄕˋ")
        latinIME.pickSuggestionManually(suggestions.getInfo(suggestions.map { it.word }.indexOf("這")))
        idle()

        // The partial pick stays in the keyboard's composition box, not in the field.
        assertEquals("", text)
        assertEquals("", composingText)
        assertEquals(0, cursor)

        pickFirstCandidate()

        assertEquals("這是", text)
        assertEquals("", composingText)
        assertEquals(2, cursor)
    }
}
