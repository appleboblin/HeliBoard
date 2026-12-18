// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Looper
import android.os.PersistableBundle
import android.text.InputType
import android.text.Spannable
import android.text.style.StyleSpan
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.zhuyin.ZhuyinEngine
import helium314.keyboard.latin.zhuyin.ZhuyinTestActions
import helium314.keyboard.latin.zhuyin.ZHUYIN_PANEL_TAG
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.LocaleUtils.constructLocale
import helium314.keyboard.latin.inputlogic.InputLogic
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.mainLayoutNameOrQwerty
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.typinglog.RecordingTypingLog
import helium314.keyboard.latin.typinglog.TypingLogs
import helium314.keyboard.latin.settings.Settings
import io.github.appleboblin.zhuyin.InMemoryUserDictionaryStore
import io.github.appleboblin.zhuyin.ZhuyinLexicon
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Drives the controller through LatinIME and the field shadow, with a fake
 * lexicon so each rule shows on its own. The field must never hold the
 * composition: the reading is checked in the composition box above the strip.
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
class ZhuyinControllerTest {
    private companion object {
        const val COMPOSITION_BOX_TAG = "zhuyin_composition_box"
    }

    private class FakeLexicon(
        private val readings: Map<String, List<String>>,
        private val next: Map<String, List<String>> = emptyMap()
    ) : ZhuyinLexicon {
        override fun candidates(reading: String): List<String>? = readings[reading]

        override fun prefixCandidates(prefix: String, limit: Int): List<String> = emptyList()

        override fun isLegalBaseSyllable(syllable: String): Boolean = false

        override fun nextWords(previous: String): List<String> = next[previous].orEmpty()
    }

    private val zhuyinSubtype = SubtypeSettings
        .getResourceSubtypesForLocale("zh-TW".constructLocale())
        .first { it.mainLayoutNameOrQwerty() == "zhuyin" }

    private val store = InMemoryUserDictionaryStore()
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val text get() = ShadowInputMethodService.text
    private val composingText get() = ShadowInputMethodService.composingText
    private val cursor get() = ShadowInputMethodService.cursor
    private val suggestions get() = latinIME.mInputLogic.mSuggestedWords
    private val composerReader = InputLogic::class.java.getDeclaredField("mWordComposer").apply { isAccessible = true }
    private val composer get() = composerReader.get(latinIME.mInputLogic) as WordComposer

    @Before fun installFakeEngine() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf(
                    "ㄋ" to listOf("呢"),
                    "ㄋㄧ" to listOf("尼"),
                    "ㄋㄧˇ" to listOf("你", "妳", "擬"),
                    "ㄅㄚ" to listOf("八", "把", "吧"),
                    "ㄅㄚˉ" to listOf("八", "巴"),
                    "ㄓㄜ" to listOf("這", "蔗"),
                    "ㄓㄜˋ" to listOf("這", "蔗"),
                    "ㄓㄜˋㄕˋ" to listOf("這是"),
                    "ㄕˋ" to listOf("是", "事")
                )
            ),
            store
        )
    }

    @After fun reset() {
        Settings.getInstance().clearSensitiveClipPasted()
        latinIME.mHandler.onStartInput(
            EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, false
        )
        ShadowInputMethodService.reset()
        latinIME.prefs().edit { clear() }
        SubtypeSettings.reloadEnabledSubtypes(latinIME)
        ZhuyinEngine.resetForTesting()
        TypingLogs.resetForTesting()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** A real input view, so the controller has somewhere to attach the composition box. */
    private fun createInputView(): View {
        val inputView = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        latinIME.setInputView(inputView)
        return inputView
    }

    private fun compositionBox(inputView: View): TextView? =
        inputView.findViewWithTag(COMPOSITION_BOX_TAG)

    private fun startZhuyin(inputType: Int = InputType.TYPE_CLASS_TEXT) {
        ShadowInputMethodService.reset()
        startInput(inputType)
        latinIME.switchToSubtype(zhuyinSubtype)
        idle()
    }

    private fun startInput(inputType: Int = InputType.TYPE_CLASS_TEXT) {
        ShadowInputMethodService.currentInputType = inputType
        val editorInfo = EditorInfo().apply { this.inputType = inputType }
        latinIME.mHandler.onStartInput(editorInfo, false)
        latinIME.mHandler.onStartInputView(editorInfo, false)
        idle()
    }

    private fun setText(value: String) {
        ShadowInputMethodService.text = value
        ShadowInputMethodService.selectionStart = value.length
        ShadowInputMethodService.selectionEnd = value.length
        ShadowInputMethodService.composingStart = -1
        ShadowInputMethodService.composingEnd = -1
        startInput()
        // Starting a field from this bare EditorInfo falls back to the default
        // subtype; switch back to Zhuyin, as the real app's field would.
        latinIME.switchToSubtype(zhuyinSubtype)
        idle()
    }

    private fun type(reading: String) {
        reading.forEach { symbol ->
            latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(symbol.code))
            idle()
        }
    }

    private fun codePoint(codePoint: Int) {
        latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(codePoint))
        idle()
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
        idle()
    }

    private fun pick(index: Int) {
        latinIME.pickSuggestionManually(suggestions.getInfo(index))
        idle()
    }

    private fun pickWord(word: String) {
        val index = suggestions.map { it.word }.indexOf(word)
        assertTrue(index >= 0, "$word is not in ${suggestions.map { it.word }}")
        pick(index)
    }

    private fun moveSelection(start: Int, end: Int = start) {
        val oldStart = ShadowInputMethodService.selectionStart
        val oldEnd = ShadowInputMethodService.selectionEnd
        ShadowInputMethodService.selectionStart = start
        ShadowInputMethodService.selectionEnd = end
        latinIME.onUpdateSelection(
            oldStart,
            oldEnd,
            start,
            end,
            ShadowInputMethodService.composingStart,
            ShadowInputMethodService.composingEnd
        )
        idle()
    }

    @Test fun typingShowsTheCompositionCandidatesAndSelection() {
        val inputView = createInputView()
        startZhuyin()

        type("ㄋㄧˇ")

        // The field stays empty: the reading is only in the box above the strip.
        assertEquals("", text)
        assertEquals("", composingText)
        assertEquals(0, cursor)
        val box = assertNotNull(compositionBox(inputView))
        assertTrue(box.isVisible)
        assertEquals("ㄋㄧˇ", box.text.toString())
        assertEquals(
            latinIME.getString(R.string.zhuyin_composition_box_description, "ㄋㄧˇ"),
            box.contentDescription.toString()
        )
        assertEquals(
            View.ACCESSIBILITY_LIVE_REGION_POLITE,
            box.accessibilityLiveRegion
        )
        assertEquals(3, suggestions.size)
        assertEquals(listOf("你", "妳", "擬"), suggestions.map { it.word })
        assertFalse(suggestions.willAutoCorrect)

        pick(1)

        assertEquals("妳", text)
        assertEquals("", composingText)
        assertEquals(1, cursor)
        assertFalse(box.isVisible)
    }

    @Test fun theFieldNeverHoldsTheReadingWhileTyping() {
        val inputView = createInputView()
        startZhuyin()

        type("ㄓㄜˋㄕˋ")

        assertEquals("", text)
        assertEquals("", composingText)
        assertEquals(-1, ShadowInputMethodService.composingStart)
        assertEquals("ㄓㄜˋㄕˋ", assertNotNull(compositionBox(inputView)).text.toString())
    }

    @Test fun aPartialPickStaysInTheCompositionBoxUntilTheRestIsPicked() {
        val inputView = createInputView()
        startZhuyin()

        type("ㄓㄜˋㄕˋ")
        pickWord("這")

        // The pick converts the first syllable but commits nothing to the field.
        assertEquals("", text)
        assertEquals("", composingText)
        val box = assertNotNull(compositionBox(inputView))
        assertEquals("這ㄕˋ", box.text.toString())
        // The converted part is styled differently from the reading still being typed.
        val converted = (box.text as Spannable).getSpans(0, 1, StyleSpan::class.java)
        assertTrue(converted.isNotEmpty())
        assertEquals(listOf("是", "事"), suggestions.map { it.word })

        pickWord("是")

        assertEquals("這是", text)
        assertEquals("", composingText)
        assertEquals(2, cursor)
        assertEquals(-1, ShadowInputMethodService.composingStart)
    }

    @Test fun backspaceUndoesTheNewestPickInTheCompositionBox() {
        val inputView = createInputView()
        startZhuyin()

        type("ㄓㄜˋㄕˋ")
        pickWord("這")
        delete()

        // The pick is undone in the box; the field was never touched.
        assertEquals("", text)
        assertEquals("", composingText)
        val box = assertNotNull(compositionBox(inputView))
        assertEquals("ㄓㄜˋㄕˋ", box.text.toString())
        val converted = (box.text as Spannable).getSpans(0, box.text.length, StyleSpan::class.java)
        assertEquals(0, converted.size)

        pickWord("這是")
        assertEquals("這是", text)
    }

    @Test fun backspaceAfterAPartialPickAndTypingUndoesThePickInsteadOfGettingStuck() {
        val inputView = createInputView()
        startZhuyin()

        type("ㄓㄜˋㄕˋ")
        pickWord("這")
        type("ㄏ")
        val box = assertNotNull(compositionBox(inputView))
        assertEquals("這ㄕˋㄏ", box.text.toString())

        delete()
        assertEquals("這ㄕˋ", box.text.toString())
        delete()
        assertEquals("這ㄕ", box.text.toString())
        delete()
        assertEquals("這", box.text.toString())

        // Backspace at the reading's start with the pick still pending undoes it,
        // restoring the first syllable (the ㄕˋ was deleted above).
        delete()
        assertEquals("ㄓㄜˋ", box.text.toString())
        assertEquals("", text)

        codePoint(Constants.CODE_ENTER)
        assertEquals("這", text)
        assertEquals("", composingText)
    }

    @Test fun doubleSpaceAfterChineseTypesTwoSpacesNotAPeriod() {
        startZhuyin()

        type("ㄋㄧˇ")
        pick(0)
        codePoint(Constants.CODE_SPACE)
        codePoint(Constants.CODE_SPACE)

        // HeliBoard's double-space period would give "你. "; Chinese text never wants it.
        assertEquals("你  ", text)
    }

    @Test fun spaceAddsTheFirstToneWhenTheLastSyllableHasNone() {
        val inputView = createInputView()
        startZhuyin()

        type("ㄅㄚ")
        codePoint(Constants.CODE_SPACE)

        assertEquals("", text)
        assertEquals("", composingText)
        assertEquals("ㄅㄚˉ", assertNotNull(compositionBox(inputView)).text.toString())
        // The engine also promotes the common neutral-tone particle 吧.
        assertEquals(listOf("八", "巴", "吧"), suggestions.map { it.word })

        pick(0)
        assertEquals("八", text)
        assertEquals("", composingText)
    }

    @Test fun spaceWithAFullReadingCyclesRatherThanCommitting() {
        val inputView = createInputView()
        startZhuyin()

        type("ㄋㄧˇ")
        codePoint(Constants.CODE_SPACE)

        assertEquals("", text)
        assertEquals("", composingText)
        assertEquals(0, cursor)
        assertEquals("ㄋㄧˇ", assertNotNull(compositionBox(inputView)).text.toString())
        assertEquals(listOf("你", "妳", "擬"), suggestions.map { it.word })
    }

    @Test fun backspaceEditsTheReadingAndStopsAtItsStart() {
        val inputView = createInputView()
        startZhuyin()

        type("ㄋㄧˇ")
        delete()
        assertEquals("", text)
        assertEquals("", composingText)
        assertEquals("ㄋㄧ", assertNotNull(compositionBox(inputView)).text.toString())

        delete()
        assertEquals("", text)
        assertEquals("ㄋ", assertNotNull(compositionBox(inputView)).text.toString())

        // Backspace keeps deleting the reading (the field cursor no longer moves the
        // reading caret); the field itself is never touched.
        delete()
        assertEquals("", text)
        assertEquals("", composingText)
        assertEquals("", assertNotNull(compositionBox(inputView)).text.toString())
        assertFalse(assertNotNull(compositionBox(inputView)).isVisible)
    }

    @Test fun enterConvertsTheReadingToTheHighlightedCandidate() {
        val inputView = createInputView()
        startZhuyin()

        type("ㄋㄧˇ")
        assertEquals("", text)

        codePoint(Constants.CODE_ENTER)

        assertEquals("你", text)
        assertEquals("", composingText)
        assertEquals(1, cursor)
        assertFalse(assertNotNull(compositionBox(inputView)).isVisible)
    }

    @Test fun shiftEnterCommitsTheRawReading() {
        startZhuyin()

        type("ㄋㄧˇ")
        assertEquals("", text)

        shiftEnter()

        assertEquals("ㄋㄧˇ", text)
        assertEquals("", composingText)
        assertEquals(3, cursor)
        assertEquals(0, suggestions.size)
    }

    @Test fun shiftEnterWithNothingComposingStillTypesANewLine() {
        startZhuyin()
        setText("你")

        shiftEnter()

        assertEquals("你\n", text)
    }

    private fun shiftEnter() {
        latinIME.onEvent(
            Event.createSoftwareKeypressEvent(
                Event.NOT_A_CODE_POINT,
                KeyCode.SHIFT_ENTER,
                0,
                Constants.NOT_A_COORDINATE,
                Constants.NOT_A_COORDINATE,
                false
            )
        )
        idle()
    }

    @Test fun aPunctuationKeyFinishesTheCompositionFirst() {
        val inputView = createInputView()
        startZhuyin()

        type("ㄋㄧˇ")
        type("，")

        assertEquals("你，", text)
        assertEquals("", composingText)
        assertEquals(2, cursor)
        assertFalse(assertNotNull(compositionBox(inputView)).isVisible)
    }

    @Test fun aCursorMoveWhileComposingKeepsTheReadingAndFinishingCommitsAtTheNewCursor() {
        val inputView = createInputView()
        startZhuyin()
        setText("abc")
        type("ㄋㄧˇ")

        assertEquals("abc", text)
        assertEquals("ㄋㄧˇ", assertNotNull(compositionBox(inputView)).text.toString())

        // The user moves the field cursor while the reading is in the box.
        moveSelection(1)
        assertEquals("abc", text)
        assertEquals("", composingText)
        assertEquals("ㄋㄧˇ", assertNotNull(compositionBox(inputView)).text.toString())

        // Finishing commits at the field's cursor, not at an old composition start.
        codePoint(Constants.CODE_ENTER)

        assertEquals("a你bc", text)
        assertEquals("", composingText)
        assertEquals(2, cursor)
        assertFalse(assertNotNull(compositionBox(inputView)).isVisible)
    }

    @Test fun movingTheCursorAfterAPickForgetsTheNextWords() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄋㄧˇ" to listOf("你", "妳")),
                next = mapOf("你" to listOf("好", "是"))
            ),
            InMemoryUserDictionaryStore()
        )
        startZhuyin()
        setText("abc")
        type("ㄋㄧˇ")
        pick(0)

        assertEquals("abc你", text)
        assertEquals("好", suggestions.getWord(0))

        // The cursor leaves the word the next words belong to, so they no
        // longer describe what a tap would insert at the new cursor.
        moveSelection(1)

        assertEquals(0, suggestions.size)
    }

    @Test fun backspaceAfterACursorMoveDeletesTheWholeCharacterBeforeIt() {
        startZhuyin()
        setText("a😀b")

        // The cursor moves to just after the emoji, without anything composing.
        moveSelection(3)
        delete()

        // Deleting half a surrogate pair would leave "a?b" with a broken emoji.
        assertEquals("ab", text)
        assertEquals(1, cursor)
    }

    @Test fun focusLossCommitsTheReadingAtTheCursorAndHidesTheBox() {
        val inputView = createInputView()
        startZhuyin()

        type("ㄋㄧˇ")
        assertEquals("", text)

        latinIME.mHandler.onFinishInputView(false)
        idle()

        assertEquals("你", text)
        assertEquals("", composingText)
        assertFalse(assertNotNull(compositionBox(inputView)).isVisible)
    }

    @Test fun aToneWithNothingComposingIsIgnored() {
        startZhuyin()

        type("ˇ")

        assertEquals("", text)
        assertEquals("", composingText)
        assertEquals(0, suggestions.size)
    }

    @Test fun backspaceWithNothingComposingStillDeletesFieldText() {
        startZhuyin()
        setText("abc")

        delete()

        assertEquals("ab", text)
        assertEquals(2, cursor)
    }

    @Test fun pickTheSecondCandidateCommitsIt() {
        startZhuyin()

        type("ㄓㄜˋ")
        assertEquals("這", suggestions.getWord(0))

        pick(1)

        assertEquals("蔗", text)
        assertEquals("", composingText)
    }

    @Test fun typingAfterACommitStartsAtTheCaret() {
        val inputView = createInputView()
        startZhuyin()

        type("ㄋㄧˇ")
        pick(0)
        assertEquals("你", text)

        type("ㄅㄚ")

        assertEquals("你", text)
        assertEquals("", composingText)
        assertEquals(1, cursor)
        assertEquals("ㄅㄚ", assertNotNull(compositionBox(inputView)).text.toString())
    }

    @Test fun switchingToEnglishFinishesTheReadingAndReturnsToTheEnglishPath() {
        startZhuyin()
        type("ㄋㄧˇ")
        assertEquals("你", suggestions.getWord(0))
        assertEquals("", text)

        val english = SubtypeSettings.getResourceSubtypesForLocale("en-US".constructLocale())
            .first { it.mainLayoutNameOrQwerty() == "qwerty" }
        latinIME.switchToSubtype(english)
        idle()

        // The subtype change ends input: the highlighted candidate is committed
        // at the cursor and no raw reading is left in the field.
        assertEquals("你", text)
        assertEquals("", composingText)
        assertFalse(latinIME.mInputLogic.isZhuyinActive())

        // A word touching the committed CJK character has no composing span on
        // this path, so start the English word after a space, as on the phone.
        codePoint(Constants.CODE_SPACE)
        type("hello")

        assertEquals("你 hello", text)
        assertEquals("hello", composingText)
        // English letters go through WordComposer again, not the Zhuyin session.
        assertTrue(composer.isComposingWord)
        assertEquals("hello", composer.typedWord)
        // The strip is the normal one again, not the controller's candidates.
        // This test environment loads no main dictionary, so it is empty.
        assertFalse(latinIME.mInputLogic.isZhuyinStripSuggestions(suggestions))
        assertTrue(suggestions.isEmpty())
    }

    @Test fun aComposingSpanAlreadyInTheFieldIsKeptAsText() {
        val inputView = createInputView()
        startZhuyin()
        setText("she and")
        moveSelection(3)
        // A composing span on "she", like one left by resumed suggestions.
        ShadowInputMethodService.composingStart = 0
        ShadowInputMethodService.composingEnd = 3

        type("ㄋㄧˇ")

        assertEquals("she and", text)
        assertEquals("", composingText)
        assertEquals(3, cursor)
        assertEquals("ㄋㄧˇ", assertNotNull(compositionBox(inputView)).text.toString())

        pick(0)

        // The foreign span was finished as text, so the pick lands after "she".
        assertEquals("she你 and", text)
        assertEquals(4, cursor)
    }

    @Test fun tappingANextWordAfterAPickCommitsIt() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄋㄧˇ" to listOf("你", "妳")),
                next = mapOf("你" to listOf("好", "是"), "好" to listOf("嗎"))
            ),
            InMemoryUserDictionaryStore()
        )
        startZhuyin()

        type("ㄋㄧˇ")
        pick(0)
        assertEquals("你", text)
        assertEquals(listOf("好", "是", "的"), suggestions.map { it.word })

        pick(0)

        // The tap goes through pickNextWord with nothing composing: it commits
        // the next word, not a candidate from an empty reading.
        assertEquals("你好", text)
        assertEquals("", composingText)
        assertEquals(2, cursor)
        assertEquals(listOf("嗎"), suggestions.map { it.word })
    }

    @Test fun turningIncognitoOnMidFieldStopsTheNextPickBeingLearned() {
        startZhuyin()
        assertEquals(0, store.learningEntryCount())

        toggleIncognito()
        assertTrue(Settings.getValues().mIncognitoModeEnabled)

        type("ㄋㄧˇ")
        pickWord("你")

        assertEquals("你", text)
        assertEquals(0, store.learningEntryCount())
    }

    @Test fun turningIncognitoOffMidFieldLetsTheNextPickBeLearned() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, true) }
        startZhuyin()
        assertTrue(Settings.getValues().mIncognitoModeEnabled)

        toggleIncognito()
        assertFalse(Settings.getValues().mIncognitoModeEnabled)

        type("ㄋㄧˇ")
        pickWord("你")

        assertEquals("你", text)
        assertEquals(listOf("ㄋㄧˇ" to "你"), store.getLearning().map { it.reading to it.word })
    }

    @Test fun aNoSuggestionsFieldDoesNotLearnButStillRanksStoredWords() {
        repeat(10) { store.recordSelection("ㄋㄧˇ", "擬") }
        startZhuyin(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)

        type("ㄋㄧˇ")
        // Stored words still rank while learning is off, as if the field were private.
        assertEquals(listOf("擬", "你", "妳"), suggestions.map { it.word })
        assertEquals(1, store.learningEntryCount())

        pickWord("你")

        assertEquals("你", text)
        assertEquals(1, store.learningEntryCount())
        assertEquals(listOf("ㄋㄧˇ" to "擬"), store.getLearning().map { it.reading to it.word })
    }

    @Test fun aNormalFieldStillLearnsWhenEnglishSuggestionsAndAutocorrectAreOff() {
        // The user turned English suggestions and autocorrect off, so English looks
        // nothing up here. Zhuyin still shows its candidates, so the field must learn.
        latinIME.prefs().edit {
            putBoolean(Settings.PREF_SHOW_SUGGESTIONS, false)
            putBoolean(Settings.PREF_AUTO_CORRECTION, false)
        }
        startZhuyin()
        assertFalse(Settings.getValues().needsToLookupSuggestions())

        type("ㄋㄧˇ")
        assertEquals(listOf("你", "妳", "擬"), suggestions.map { it.word })

        pickWord("你")

        assertEquals("你", text)
        assertEquals(1, store.learningEntryCount())
        assertEquals(listOf("ㄋㄧˇ" to "你"), store.getLearning().map { it.reading to it.word })
    }

    @Test fun aNoSuggestionsFieldLearnsWhenAlwaysShowSuggestionsIsOn() {
        // The user asked for suggestions everywhere, so this field wants them even though
        // it says no. Learning follows the field half, as English does.
        latinIME.prefs().edit { putBoolean(Settings.PREF_ALWAYS_SHOW_SUGGESTIONS, true) }
        startZhuyin(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        assertFalse(Settings.getValues().mInputAttributes.mShouldShowSuggestions)

        type("ㄋㄧˇ")
        pickWord("你")

        assertEquals("你", text)
        assertEquals(listOf("ㄋㄧˇ" to "你"), store.getLearning().map { it.reading to it.word })
    }

    @Test fun aPickRightAfterIncognitoTurnsOnStillCommitsTheTappedWord() {
        repeat(10) { store.recordSelection("ㄋㄧˇ", "擬") }
        startZhuyin()
        type("ㄋㄧˇ")
        // The learned word is ranked first, so the strip's order differs from
        // the private list the controller reads again at the pick.
        assertEquals(listOf("擬", "你", "妳"), suggestions.map { it.word })
        assertEquals(1, store.learningEntryCount())

        toggleIncognito()
        pickWord("你")

        assertEquals("你", text)
        assertEquals(1, store.learningEntryCount())
    }

    @Test fun aWordOfferedForBothSpansIsListedOnceAtItsFirstPlace() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf(
                    // The untoned key lets the engine split ㄓㄜˋ into a syllable.
                    "ㄓㄜ" to listOf("這", "蔗"),
                    "ㄓㄜˋ" to listOf("這", "蔗"),
                    "ㄓㄜˋㄕˋ" to listOf("這"),
                    "ㄕˋ" to listOf("是", "事")
                )
            ),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        startZhuyin()

        type("ㄓㄜˋㄕˋ")
        // 這 is offered for the whole reading and again for ㄓㄜˋ alone. The
        // engine's longer list keeps it only at the first place, for the whole
        // reading; 蔗 still covers just ㄓㄜˋ.
        assertEquals(listOf("這", "蔗"), suggestions.map { it.word })

        pickWord("蔗")

        // The partial pick leaves ㄕˋ to be typed.
        assertEquals("", text)
        assertEquals("", composingText)
        assertEquals("蔗ㄕˋ", assertNotNull(compositionBox(inputView)).text.toString())
        assertEquals(listOf("是", "事"), suggestions.map { it.word })

        pickWord("是")
        assertEquals("蔗是", text)
    }

    /** What the toolbar's incognito key does: flips the setting, not the session's flags. */
    private fun toggleIncognito() {
        Settings.getInstance().toggleAlwaysIncognitoMode()
        idle()
    }

    @Test fun candidatesHideAToolbarThatAutoShowOpened() {
        // A real strip, as on the phone. "Auto show toolbar" opens the toolbar when a field
        // starts; with auto-hide off (the default), English suggestions would leave it open.
        val inputView = createInputView()
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        val toolbar = strip.findViewById<View>(R.id.toolbar_container)
        val candidates = strip.findViewById<View>(R.id.suggestions_strip)
        startZhuyin()
        strip.setToolbarVisibility(true)
        assertTrue(toolbar.isVisible)
        assertFalse(candidates.isVisible)

        type("ㄋㄧˇ")

        assertEquals("你", suggestions.getWord(0))
        assertEquals("", text)
        assertFalse(toolbar.isVisible)
        assertTrue(candidates.isVisible)
    }

    @Test fun toolbarKeysOnlyGetsItsToolbarBackWhenTheListEmpties() {
        // "Toolbar keys only" has no expand key: hiding its toolbar for the candidates
        // must not lose it for good.
        latinIME.prefs().edit { putString(Settings.PREF_TOOLBAR_MODE, "TOOLBAR_KEYS") }
        startZhuyin()
        val inputView = createInputView()
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        val toolbar = strip.findViewById<View>(R.id.toolbar_container)
        strip.setToolbarVisibility(true)

        type("ㄋㄧˇ")
        assertFalse(toolbar.isVisible)

        // a raw commit leaves no candidates and no next words
        shiftEnter()
        assertEquals("ㄋㄧˇ", text)
        assertEquals(0, suggestions.size)
        assertTrue(toolbar.isVisible)
    }

    @Test fun toolbarKeysOnlyCanGetItsToolbarBackWhileNextWordsShow() {
        // After a pick, next words keep the list from emptying, so the toolbar
        // only comes back through the expand key.
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄋㄧˇ" to listOf("你", "妳")),
                next = mapOf("你" to listOf("好", "是"))
            ),
            InMemoryUserDictionaryStore()
        )
        latinIME.prefs().edit { putString(Settings.PREF_TOOLBAR_MODE, "TOOLBAR_KEYS") }
        startZhuyin()
        val inputView = createInputView()
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        val toolbar = strip.findViewById<View>(R.id.toolbar_container)
        val list = strip.findViewById<View>(R.id.suggestions_strip)
        val expandKey = strip.findViewById<View>(R.id.suggestions_strip_toolbar_key)
        assertTrue(toolbar.isVisible)
        assertFalse(expandKey.isVisible)

        type("ㄋㄧˇ")
        assertFalse(toolbar.isVisible)
        assertTrue(expandKey.isVisible)

        pick(0)
        assertEquals("你", text)
        assertEquals("好", suggestions.getWord(0))
        assertFalse(toolbar.isVisible)
        assertTrue(expandKey.isVisible)

        expandKey.performClick()
        assertTrue(toolbar.isVisible)
        assertFalse(list.isVisible)

        // and back to the next words
        expandKey.performClick()
        assertFalse(toolbar.isVisible)
        assertTrue(list.isVisible)
    }

    @Test fun hiddenToolbarShowsTheStripWhileZhuyinHasSomethingToShow() {
        // In "Hidden" toolbar mode the strip has no toolbar and normally no row.
        // Zhuyin candidates are the only way to turn a reading into text, so the
        // row appears while composing and while next words are offered.
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄋㄧˇ" to listOf("你", "妳")),
                next = mapOf("你" to listOf("好", "是"))
            ),
            InMemoryUserDictionaryStore()
        )
        latinIME.prefs().edit { putString(Settings.PREF_TOOLBAR_MODE, "HIDDEN") }
        startZhuyin()
        val inputView = createInputView()
        val container = inputView.findViewById<View>(R.id.strip_container)
        assertFalse(container.isVisible)

        type("ㄋㄧˇ")
        assertEquals("你", suggestions.getWord(0))
        assertTrue(container.isVisible)

        pick(0)
        assertEquals("你", text)
        assertEquals("好", suggestions.getWord(0))
        assertTrue(container.isVisible)

        // Moving the cursor drops the next-word context and leaves the row empty.
        moveSelection(0)
        assertEquals(0, suggestions.size)
        assertFalse(container.isVisible)
    }

    @Test fun clearingTheTestFieldDropsTheCompositionAndStrip() {
        val inputView = createInputView()
        startZhuyin()
        type("ㄋㄧˇ")
        val box = assertNotNull(compositionBox(inputView))
        assertTrue(box.isVisible)
        assertTrue(suggestions.size > 0)

        // The debug test field's Clear empties the field and tells the keyboard.
        ShadowInputMethodService.text = ""
        assertNotNull(ZhuyinTestActions.clearComposition).run()
        idle()

        assertEquals("", text)
        assertFalse(box.isVisible)
        assertEquals(0, suggestions.size)
    }

    @Test fun backspacingTheWholeReadingLeavesNothingBehind() {
        startZhuyin()
        setText("你")

        type("ㄋㄧ")
        delete()
        delete()

        // the last symbol must go too, and the caret stays after the earlier text
        assertEquals("你", text)
        assertEquals("", composingText)
        assertEquals(1, cursor)
    }

    @Test fun theSelectedCandidateIsBrighterThanTheRest() {
        val strip = realStrip()
        startZhuyin()

        type("ㄋㄧˇ")

        val colors = Settings.getValues().mColors
        val views = stripWordViews(strip)
        assertEquals(listOf("你", "妳", "擬"), views.map { it.text.toString() })
        // The engine selects the first candidate, so the strip shows it in the full
        // text colour and dims the rest like key hints, as Gboard does.
        assertEquals(colors.get(ColorType.SUGGESTION_AUTO_CORRECT), views[0].currentTextColor)
        assertEquals(colors.get(ColorType.KEY_HINT_TEXT), views[1].currentTextColor)
        assertEquals(colors.get(ColorType.KEY_HINT_TEXT), views[2].currentTextColor)
    }

    @Test fun spaceMovesTheSelectedCandidateThroughTheStrip() {
        val inputView = createInputView()
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        startZhuyin()

        type("ㄋㄧˇ")
        assertEquals("你", highlightedWord(strip))

        codePoint(Constants.CODE_SPACE)

        // Space cycles rather than committing; the reading stays in the box.
        assertEquals("", text)
        assertEquals("", composingText)
        assertEquals("ㄋㄧˇ", assertNotNull(compositionBox(inputView)).text.toString())
        assertEquals("妳", highlightedWord(strip))

        codePoint(Constants.CODE_SPACE)
        assertEquals("擬", highlightedWord(strip))

        // The highlight wraps round to the first candidate.
        codePoint(Constants.CODE_SPACE)
        assertEquals("你", highlightedWord(strip))
        assertEquals("", text)
    }

    @Test fun spacePastTheLastVisibleCandidateScrollsTheStrip() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = mapOf("ㄋㄧˇ" to listOf("你", "妳", "擬", "旎", "薿", "伱"))),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        layoutStrip(strip, 240)
        startZhuyin()

        type("ㄋㄧˇ")
        // More than three fit, and the down arrow leads to the rest.
        val firstRow = stripWords(strip)
        assertEquals(listOf("你", "妳", "擬"), firstRow)
        assertNotNull(strip.findViewById<View>(R.id.zhuyin_more_key))

        // Space through the visible candidates; once the selection passes the
        // last one, the strip scrolls and keeps the selected one in the row.
        codePoint(Constants.CODE_SPACE)
        codePoint(Constants.CODE_SPACE)
        codePoint(Constants.CODE_SPACE)

        assertEquals(listOf("妳", "擬", "旎"), stripWords(strip))
        assertEquals("旎", highlightedWord(strip))
        assertEquals("ㄋㄧˇ", assertNotNull(compositionBox(inputView)).text.toString())
        assertEquals("", text)

        // One more keeps the highlight visible and brings in the next candidate.
        codePoint(Constants.CODE_SPACE)
        assertEquals(listOf("擬", "旎", "薿"), stripWords(strip))
        assertEquals("薿", highlightedWord(strip))

        // A tap still picks the word under the finger, through the scrolled window.
        stripWordViews(strip).first { it.text.toString() == "旎" }.performClick()
        idle()
        assertEquals("旎", text)
    }

    @Test fun spaceKeepsTheSelectionVisiblePastTheStripsEighteenEntries() {
        val candidates = "一二三四五六七八九十甲乙丙丁戊己庚辛壬癸子丑寅卯辰"
            .map { it.toString() }
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = mapOf("ㄋㄧˇ" to candidates)),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        layoutStrip(strip, 240)
        startZhuyin()

        type("ㄋㄧˇ")
        // The engine starts on the first candidate; 20 spaces select the 21st.
        repeat(20) { codePoint(Constants.CODE_SPACE) }

        // The strip holds 18 entries, so its window starts after the candidates
        // already shown and still ends with the selected one.
        assertEquals(listOf("壬", "癸", "子"), stripWords(strip))
        assertEquals("子", highlightedWord(strip))
        assertEquals("ㄋㄧˇ", assertNotNull(compositionBox(inputView)).text.toString())
        assertEquals("", text)
    }

    @Test fun afterSpaceScrollsPastTheWindowTheArrowKeepsTheFollowingCandidates() {
        val candidates = "一二三四五六七八九十甲乙丙丁戊己庚辛壬癸子丑寅"
            .map { it.toString() }
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = mapOf("ㄋㄧˇ" to candidates)),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        layoutStrip(strip, 240)
        startZhuyin()

        type("ㄋㄧˇ")
        repeat(20) { codePoint(Constants.CODE_SPACE) }
        assertEquals("子", highlightedWord(strip))

        // The window around the selected candidate keeps the ones after it,
        // so the panel continues the list without skipping any.
        val arrow = assertNotNull(strip.findViewById<View>(R.id.zhuyin_more_key))
        arrow.performClick()
        idle()
        layoutPanel(inputView)

        assertEquals(listOf("丑", "寅"), panelWords(inputView))
    }

    @Test fun enterCommitsTheSelectedCandidate() {
        val inputView = createInputView()
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        startZhuyin()

        type("ㄋㄧˇ")
        codePoint(Constants.CODE_SPACE)
        assertEquals("妳", highlightedWord(strip))

        codePoint(Constants.CODE_ENTER)

        assertEquals("妳", text)
        assertEquals("", composingText)
        assertEquals(1, cursor)
        assertFalse(assertNotNull(compositionBox(inputView)).isVisible)
    }

    @Test fun punctuationFinishesWithTheSelectedCandidate() {
        val inputView = createInputView()
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        startZhuyin()

        type("ㄋㄧˇ")
        codePoint(Constants.CODE_SPACE)
        codePoint(Constants.CODE_SPACE)
        assertEquals("擬", highlightedWord(strip))

        type("，")

        assertEquals("擬，", text)
        assertEquals("", composingText)
        assertEquals(2, cursor)
        assertFalse(assertNotNull(compositionBox(inputView)).isVisible)
    }

    @Test fun aDigitFinishesWithTheSelectedCandidate() {
        val inputView = createInputView()
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        startZhuyin()

        type("ㄋㄧˇ")
        codePoint(Constants.CODE_SPACE)
        assertEquals("妳", highlightedWord(strip))

        codePoint('1'.code)

        assertEquals("妳1", text)
        assertEquals("", composingText)
        assertEquals(2, cursor)
        assertFalse(assertNotNull(compositionBox(inputView)).isVisible)
    }

    @Test fun tappingACandidateStillPicksTheTappedOneAfterSpace() {
        val strip = realStrip()
        startZhuyin()

        type("ㄋㄧˇ")
        codePoint(Constants.CODE_SPACE)
        codePoint(Constants.CODE_SPACE)
        assertEquals("擬", highlightedWord(strip))

        // The tap picks the candidate under the finger, not the highlighted one.
        stripWordViews(strip).first { it.text.toString() == "妳" }.performClick()
        idle()

        assertEquals("妳", text)
        assertEquals("", composingText)
    }

    @Test fun nextWordsHaveNoSelectedCandidate() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄋㄧˇ" to listOf("你", "妳")),
                next = mapOf("你" to listOf("好", "是"))
            ),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        startZhuyin()

        type("ㄋㄧˇ")
        assertEquals("你", highlightedWord(strip))

        pick(0)

        assertEquals("你", text)
        // The arrow takes room from the row, so only the first two next words
        // fit; the rest are the panel's.
        assertEquals(listOf("好", "是"), stripWords(strip))
        // A committed word's continuations are not a selection; none is highlighted.
        assertEquals(null, highlightedWord(strip))
        val normalColor = Settings.getValues().mColors.get(ColorType.SUGGESTED_WORD)
        assertTrue(stripWordViews(strip).all { it.currentTextColor == normalColor })
    }

    @Test fun punctuationAfterAPickClearsTheNextWords() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄋㄧˇ" to listOf("你", "妳")),
                next = mapOf("你" to listOf("好", "是"))
            ),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        startZhuyin()

        type("ㄋㄧˇ")
        pick(0)
        assertEquals("好", stripWords(strip).first())

        type("，")

        assertEquals("你，", text)
        assertEquals(0, suggestions.size)
        assertEquals(emptyList(), stripWords(strip))
    }

    private fun stripWordViews(strip: SuggestionStripView): List<TextView> {
        val list = strip.findViewById<android.view.ViewGroup>(R.id.suggestions_strip)
        return (0 until list.childCount).map { list.getChildAt(it) }
            .filterIsInstance<TextView>()
            .filter { it.text.isNotEmpty() }
    }

    private fun stripWords(strip: SuggestionStripView): List<String> =
        stripWordViews(strip).map { it.text.toString() }

    /** The word in the selected colour, which is how the strip shows the engine's highlight. */
    private fun highlightedWord(strip: SuggestionStripView): String? {
        val selectedColor = Settings.getValues().mColors.get(ColorType.SUGGESTION_AUTO_CORRECT)
        return stripWordViews(strip).singleOrNull { it.currentTextColor == selectedColor }
            ?.text?.toString()
    }

    /** A real strip laid out at [width] pixels, as it is on the phone. */
    private fun realStrip(width: Int = 1080): SuggestionStripView {
        val strip = createInputView().findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        layoutStrip(strip, width)
        return strip
    }

    private fun layoutStrip(strip: SuggestionStripView, width: Int) {
        strip.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        strip.layout(0, 0, width, strip.measuredHeight)
    }

    /** Gives the panel a phone-sized area, as the keyboard view gives it one. */
    private fun layoutPanel(inputView: View, width: Int = 1080, height: Int = 400) {
        val panel = assertNotNull(inputView.findViewWithTag<View>(ZHUYIN_PANEL_TAG))
        panel.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        panel.layout(0, 0, width, height)
    }

    private fun panelWords(inputView: View): List<String> {
        val panel = inputView.findViewWithTag<android.view.ViewGroup>(ZHUYIN_PANEL_TAG)
            ?: return emptyList()
        return (0 until panel.childCount).map { panel.getChildAt(it) }
            .filterIsInstance<TextView>()
            .map { it.text.toString() }
    }

    /** The labels in the more-suggestions popup, top to bottom, left to right. */
    private fun moreSuggestionLabels(strip: SuggestionStripView): List<String> {
        val popup = SuggestionStripView::class.java.getDeclaredField("moreSuggestionsView")
            .apply { isAccessible = true }.get(strip) as helium314.keyboard.keyboard.KeyboardView
        val keys = popup.keyboard!!.sortedKeys.filter { !it.label.isNullOrEmpty() }
        return keys.groupBy { it.y }.toSortedMap().values
            .flatMap { row -> row.sortedBy { it.x }.map { it.label!! } }
    }

    @Test fun candidatesReadLeftToRightMostLikelyFirst() {
        val strip = realStrip()
        startZhuyin()

        type("ㄋㄧˇ")

        assertEquals(listOf("你", "妳", "擬"), stripWords(strip))
        // the left slot is the engine's first candidate, and tapping it picks that one
        val list = strip.findViewById<android.view.ViewGroup>(R.id.suggestions_strip)
        (0 until list.childCount).map { list.getChildAt(it) }
            .filterIsInstance<android.widget.TextView>()
            .first { it.text.isNotEmpty() }
            .performClick()
        idle()
        assertEquals("你", text)
    }

    @Test fun nextWordsReadLeftToRightMostLikelyFirst() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄋㄧˇ" to listOf("你", "妳")),
                next = mapOf("你" to listOf("好", "是"))
            ),
            InMemoryUserDictionaryStore()
        )
        val strip = realStrip()
        startZhuyin()

        type("ㄋㄧˇ")
        pick(0)

        assertEquals(suggestions.map { it.word }.take(3), stripWords(strip))
        assertEquals("好", stripWords(strip).first())
    }

    @Test fun otherListsKeepTheMostLikelyInTheCenter() {
        val strip = realStrip()
        val words = listOf("one", "two", "three").map { word ->
            helium314.keyboard.latin.suggestions.SuggestedWordInfo(
                word = word,
                prevWordsContext = "",
                score = helium314.keyboard.latin.suggestions.SuggestedWordInfo.MAX_SCORE,
                kindAndFlags = helium314.keyboard.latin.suggestions.SuggestedWordInfo.KIND_PREDICTION,
                sourceDict = helium314.keyboard.latin.dictionary.Dictionary.DICTIONARY_HARDCODED,
                indexOfTouchPointOfSecondWord = helium314.keyboard.latin.suggestions.SuggestedWordInfo.NOT_AN_INDEX,
                autoCommitFirstWordConfidence = helium314.keyboard.latin.suggestions.SuggestedWordInfo.NOT_A_CONFIDENCE
            )
        }
        val list = helium314.keyboard.latin.suggestions.SuggestedWords(
            ArrayList(words), null, null, false, false, false,
            InputStyle.PREDICTION, helium314.keyboard.latin.suggestions.SuggestedWords.NOT_A_SEQUENCE_NUMBER
        )

        strip.setSuggestions(list, false)
        // HeliBoard's order: the first in the center, the second on the left
        assertEquals(listOf("two", "one", "three"), stripWords(strip))
        // No selected-candidate highlight leaks into the normal strip.
        assertEquals(null, highlightedWord(strip))

        strip.setSuggestions(list, false, true)
        assertEquals(listOf("one", "two", "three"), stripWords(strip))
        assertEquals(null, highlightedWord(strip))
    }

    @Test fun theMoreCandidatesPopupReadsLeftToRight() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = mapOf("ㄋㄧˇ" to listOf("你", "妳", "擬", "旎", "薿", "伱"))),
            InMemoryUserDictionaryStore()
        )
        // A narrow phone-width strip, so only three fit and the popup holds the rest.
        val strip = realStrip(240)
        startZhuyin()
        type("ㄋㄧˇ")
        assertEquals(listOf("你", "妳", "擬"), stripWords(strip))

        val list = strip.findViewById<android.view.ViewGroup>(R.id.suggestions_strip)
        (0 until list.childCount).map { list.getChildAt(it) }
            .filterIsInstance<android.widget.TextView>()
            .first { it.text.isNotEmpty() }
            .performLongClick()
        idle()

        assertTrue(strip.isShowingMoreSuggestionPanel)
        assertEquals(listOf("旎", "薿", "伱"), moreSuggestionLabels(strip))
    }

    @Test fun shortCandidatesFillTheRowInsteadOfThreeFixedSlots() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = mapOf("ㄋㄧˇ" to listOf("你", "妳", "擬", "旎", "薿", "伱"))),
            InMemoryUserDictionaryStore()
        )
        val strip = realStrip()
        startZhuyin()

        type("ㄋㄧˇ")

        // All six fit, most likely on the left. The arrow stays while a
        // reading is open, because the panel's column fixes a mistyped syllable.
        assertEquals(listOf("你", "妳", "擬", "旎", "薿", "伱"), stripWords(strip))
        assertNotNull(strip.findViewById<View>(R.id.zhuyin_more_key))
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun aLongCandidateTakesTheWidthItNeeds() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = mapOf("ㄋㄧˇ" to listOf("你", "這是一個很長的詞", "妳"))),
            InMemoryUserDictionaryStore()
        )
        val strip = realStrip()
        startZhuyin()

        type("ㄋㄧˇ")

        val views = stripWordViews(strip)
        assertEquals(listOf("你", "這是一個很長的詞", "妳"), views.map { it.text.toString() })
        // The phrase is wider than the one-character candidates, not an equal slot.
        assertTrue(views[1].layoutParams.width > views[0].layoutParams.width)
        assertTrue(views[1].layoutParams.width > views[2].layoutParams.width)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun aPhraseWiderThanTheRowGetsTheRowAndTheArrowStillShows() {
        val phrase = "這是一個非常非常非常長的詞語"
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = mapOf("ㄋㄧˇ" to listOf(phrase, "你", "妳"))),
            InMemoryUserDictionaryStore()
        )
        val strip = realStrip(220)
        startZhuyin()

        type("ㄋㄧˇ")

        val words = stripWordViews(strip)
        assertEquals(1, words.size)
        val arrow = assertNotNull(strip.findViewById<View>(R.id.zhuyin_more_key))
        val list = strip.findViewById<View>(R.id.suggestions_strip)
        // The phrase gets the row that is left beside the arrow.
        assertEquals(list.width - arrow.layoutParams.width, words[0].layoutParams.width)
    }

    @Test fun theArrowOpensTheRestAfterTheStripWithNothingSkipped() {
        val candidates = listOf("你", "妳", "擬", "旎", "薿", "伱")
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = mapOf("ㄋㄧˇ" to candidates)),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        layoutStrip(strip, 240)
        startZhuyin()

        type("ㄋㄧˇ")
        val shown = stripWords(strip).size
        assertEquals(3, shown)

        val arrow = assertNotNull(strip.findViewById<View>(R.id.zhuyin_more_key))
        arrow.performClick()
        idle()
        layoutPanel(inputView)

        // The panel starts with the first candidate the strip could not show.
        assertEquals(candidates.drop(shown), panelWords(inputView))
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun aTooLongCandidateDoesNotCollapseTheStripOntoTheWrongOne() {
        val phrase = "這是一個非常非常非常長的詞語"
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = mapOf("ㄋㄧˇ" to listOf(phrase, "你", "妳"))),
            InMemoryUserDictionaryStore()
        )
        val strip = realStrip(220)
        startZhuyin()

        type("ㄋㄧˇ")
        codePoint(Constants.CODE_SPACE)

        // The wide phrase took the row on its own. After Space the next
        // candidate is the highlighted one and is visible, not pushed out.
        assertEquals("你", highlightedWord(strip))
        assertTrue(stripWords(strip).contains("你"))
        assertNotNull(strip.findViewById<View>(R.id.zhuyin_more_key))
    }

    @Test fun nextWordsFillTheRowToo() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄋㄧˇ" to listOf("你", "妳")),
                next = mapOf("你" to listOf("好", "是", "的", "嗎", "呢", "吧"))
            ),
            InMemoryUserDictionaryStore()
        )
        val strip = realStrip()
        startZhuyin()

        type("ㄋㄧˇ")
        pick(0)

        assertEquals(listOf("好", "是", "的", "嗎", "呢", "吧"), stripWords(strip))
        // The arrow stays for any next words, so the panel's column is
        // reachable even when every word fits in the row.
        assertNotNull(strip.findViewById<View>(R.id.zhuyin_more_key))
    }

    @Test fun noNextWordsKeepNoArrow() {
        // Incognito turns next words off, so the strip is empty after the pick.
        latinIME.prefs().edit { putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, true) }
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = mapOf("ㄋㄧˇ" to listOf("你", "妳"))),
            InMemoryUserDictionaryStore()
        )
        val strip = realStrip()
        startZhuyin()

        type("ㄋㄧˇ")
        pick(0)

        assertTrue(stripWords(strip).isEmpty())
        assertNull(strip.findViewById<View>(R.id.zhuyin_more_key))
    }

    @Test fun typingLogRecordsZhuyinPicksAndCommits() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_TYPING_LOG_ENABLED, true) }
        val log = RecordingTypingLog()
        TypingLogs.instanceForTesting = log
        startZhuyin()

        type("ㄋㄧˇ")
        pick(1)

        val pick = log.picks.single()
        assertEquals("ㄋㄧˇ", pick.reading)
        assertEquals(listOf("你", "妳", "擬"), pick.candidates)
        assertEquals(1, pick.pickedIndex)
        assertEquals("妳", pick.pickedText)
        assertFalse(pick.partial)

        val commit = log.commits.single()
        assertEquals("妳", commit.committedText)
        assertEquals(1, commit.usedIndex)
        assertEquals(listOf("你", "妳", "擬"), commit.offered)
    }

    @Test fun typingLogRecordsPartialZhuyinPicks() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_TYPING_LOG_ENABLED, true) }
        val log = RecordingTypingLog()
        TypingLogs.instanceForTesting = log
        startZhuyin()

        type("ㄓㄜˋㄕˋ")
        pickWord("這")
        assertTrue(log.picks.single().partial)
        assertTrue(log.commits.isEmpty())

        pickWord("是")
        assertFalse(log.picks.last().partial)
        assertEquals("這是", log.commits.single().committedText)
        assertEquals(2, log.picks.size)
    }

    @Test fun typingLogRecordsZhuyinReadingDeletions() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_TYPING_LOG_ENABLED, true) }
        val log = RecordingTypingLog()
        TypingLogs.instanceForTesting = log
        startZhuyin()

        type("ㄋㄧˇ")
        delete()

        assertEquals("zhuyin", log.deletes.single().kind)
        assertEquals(1, log.deletes.single().count)
        delete()

        assertEquals(listOf(1, 1), log.deletes.map { it.count })
        assertTrue(log.deletes.all { it.kind == "zhuyin" })
        assertEquals("", text)
        assertTrue(log.commits.isEmpty())
    }

    @Test fun typingLogRecordsBackspaceAfterZhuyinCommitAsCommitted() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_TYPING_LOG_ENABLED, true) }
        val log = RecordingTypingLog()
        TypingLogs.instanceForTesting = log
        startZhuyin()

        type("ㄋㄧˇ")
        pick(0)
        assertEquals("你", text)
        delete()

        val delete = log.deletes.single()
        assertEquals("committed", delete.kind)
        assertEquals(1, delete.count)
        assertEquals("", text)
    }

    @Test fun typingLogWritesNothingWhenOffOrIncognito() {
        val log = RecordingTypingLog()
        TypingLogs.instanceForTesting = log
        startZhuyin()
        type("ㄋㄧˇ")
        delete()
        pick(0)
        assertTrue(log.isEmpty)

        latinIME.prefs().edit {
            putBoolean(Settings.PREF_TYPING_LOG_ENABLED, true)
            putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, true)
        }
        startZhuyin()
        type("ㄋㄧˇ")
        delete()
        pick(0)
        assertTrue(log.isEmpty)
    }

    @Test fun sensitiveChipPasteStopsZhuyinLoggingAndLearningForTheField() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_TYPING_LOG_ENABLED, true) }
        val log = RecordingTypingLog()
        TypingLogs.instanceForTesting = log
        createInputView()
        startZhuyin()

        val clipboard = latinIME.getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText("clip", "sensitive-zhuyin-clip-105").apply {
            description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        clipboard.setPrimaryClip(clip)
        ClipDescription::class.java.getMethod("setTimestamp", Long::class.javaPrimitiveType)
            .invoke(clip.description, System.currentTimeMillis())
        latinIME.clipboardHistoryManager.onPrimaryClipChanged()
        val chip = latinIME.clipboardHistoryManager.getClipboardSuggestionView(
            EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT },
            FrameLayout(latinIME)
        )
        assertNotNull(chip)
        chip.findViewById<TextView>(R.id.clipboard_suggestion_text).performClick()

        type("ㄋㄧˇ")
        pick(0)

        assertTrue(log.isEmpty, "Zhuyin picks after a sensitive chip paste must not be logged")
        assertEquals(0, store.learningEntryCount(),
            "Zhuyin picks after a sensitive chip paste must not be learned")
        clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
    }

    @Test fun typingLogWritesNothingInEmailOrUrlFields() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_TYPING_LOG_ENABLED, true) }
        val log = RecordingTypingLog()
        TypingLogs.instanceForTesting = log

        startZhuyin(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        type("ㄋㄧˇ")
        delete()
        pick(0)
        assertTrue(log.isEmpty)

        startZhuyin(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        type("ㄋㄧˇ")
        delete()
        pick(0)
        assertTrue(log.isEmpty)
    }
}
