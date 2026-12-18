// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.common.ComposedData
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.dictionary.DictionaryStats
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValuesForSuggestion
import helium314.keyboard.latin.suggestions.PunctuationSuggestions
import helium314.keyboard.latin.suggestions.Suggest
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import helium314.keyboard.latin.suggestions.SuggestedWords
import helium314.keyboard.latin.suggestions.SuggestionResults
import helium314.keyboard.latin.typinglog.RecordingTypingLog
import helium314.keyboard.latin.typinglog.TypingLogs
import helium314.keyboard.latin.utils.prefs
import java.util.Locale
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowLocaleManagerCompat::class,
    ShadowInputMethodManager2::class,
    ShadowInputMethodService::class,
    ShadowHandler::class,
    ShadowFacilitator2::class,
])
class TypingLogInputTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val log = RecordingTypingLog()

    @Before fun setUp() {
        TypingLogs.instanceForTesting = log
        ShadowInputMethodService.reset()
        latinIME.prefs().edit { clear() }
        // A real keyboard, so key events carry coordinates on a key.
        val inputView = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        latinIME.setInputView(inputView)
        idle()
    }

    @After fun tearDown() {
        ShadowInputMethodService.reset()
        latinIME.prefs().edit { clear() }
        TypingLogs.resetForTesting()
    }

    private fun startField(inputType: Int, imeOptions: Int = 0, enabled: Boolean = true) {
        latinIME.prefs().edit {
            putBoolean(Settings.PREF_TYPING_LOG_ENABLED, enabled)
        }
        ShadowInputMethodService.currentInputType = inputType
        ShadowInputMethodService.currentImeOptions = imeOptions
        val editorInfo = EditorInfo().apply {
            this.inputType = inputType
            this.imeOptions = imeOptions
        }
        latinIME.mHandler.onStartInput(editorInfo, false)
        latinIME.mHandler.onStartInputView(editorInfo, false)
        idle()
    }

    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()

    private fun input(letters: String) {
        letters.forEach { char ->
            val keyboard = requireNotNull(KeyboardSwitcher.getInstance().keyboard) { "no keyboard" }
            val key = requireNotNull(
                keyboard.getKey(char.code)
                    ?: keyboard.getKey(char.lowercaseChar().code)
                    ?: keyboard.getKey(char.uppercaseChar().code)
            ) { "no key for $char" }
            val x = key.x + key.width / 4
            val y = key.y + key.height / 4
            latinIME.onEvent(Event.createSoftwareKeypressEvent(char.code, 0, x, y, false))
            idle()
        }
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

    private fun deleteWord() {
        latinIME.onEvent(
            Event.createSoftwareKeypressEvent(
                Event.NOT_A_CODE_POINT,
                KeyCode.DELETE_WORD,
                0,
                Constants.NOT_A_COORDINATE,
                Constants.NOT_A_COORDINATE,
                false
            )
        )
        idle()
    }

    private fun setFieldText(value: String) {
        ShadowInputMethodService.text = value
        ShadowInputMethodService.selectionStart = value.length
        ShadowInputMethodService.selectionEnd = value.length
        ShadowInputMethodService.composingStart = -1
        ShadowInputMethodService.composingEnd = -1
        startField(InputType.TYPE_CLASS_TEXT)
    }

    private fun showPredictions(words: List<String>): List<SuggestedWordInfo> {
        val dictionary = Dictionary.PhonyDictionary("null")
        val infos = words.map { word ->
            SuggestedWordInfo(word, "", 0, SuggestedWordInfo.KIND_PREDICTION, dictionary, 0, 0)
        }
        val suggestions = SuggestedWords(
            ArrayList(infos),
            null,
            null,
            false,
            false,
            false,
            InputStyle.PREDICTION,
            SuggestedWords.NOT_A_SEQUENCE_NUMBER
        )
        latinIME.mInputLogic.setSuggestedWords(suggestions)
        return infos
    }

    private fun offerAutocorrect(typed: String, corrected: String) {
        val dictionary = Dictionary.PhonyDictionary("null")
        val typedInfo = SuggestedWordInfo(typed, "", 0, 0, dictionary, 0, 0)
        val correctedInfo = SuggestedWordInfo(corrected, "", 0, 0, dictionary, 0, 0)
        val suggestions = SuggestedWords(
            arrayListOf(typedInfo, correctedInfo),
            null,
            typedInfo,
            false,
            true,
            false,
            InputStyle.NONE,
            0
        )
        latinIME.mInputLogic.setSuggestedWords(suggestions)
    }

    @Test fun recordsEnglishCommitAutocorrectAndUndo() {
        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        input("hullo")
        offerAutocorrect("hullo", "hello")
        input(" ")

        val commit = log.commits.single()
        assertEquals("hullo", commit.typedText)
        assertEquals("hello", commit.committedText)
        assertEquals("", commit.contextBefore)
        assertEquals(listOf("hullo", "hello"), commit.offered)
        assertEquals(1, commit.usedIndex)
        assertEquals("hello", log.autocorrects.single().correctedText)
        assertEquals("hullo", log.autocorrects.single().typedText)

        delete()

        assertEquals("hullo", ShadowInputMethodService.text)
        assertEquals("hello", log.undos.single().correctedText)
        assertEquals("hullo", log.undos.single().restoredText)
        assertTrue(log.deletes.isEmpty(), "revert-autocorrect writes only the undos row")
    }

    @Test fun doubleSpaceRevertLogsOneRemovedCharacter() {
        startField(InputType.TYPE_CLASS_TEXT)
        input("a")
        input(" ")
        input(" ")
        assertEquals("a. ", ShadowInputMethodService.text)
        delete()

        assertEquals("a ", ShadowInputMethodService.text)
        val delete = log.deletes.single()
        assertEquals("committed", delete.kind)
        assertEquals(1, delete.count, "reverting \". \" to \" \" removes one code point")
    }

    @Test fun swapPunctuationRevertLogsNoDelete() {
        startField(InputType.TYPE_CLASS_TEXT)
        input("hi")
        input(" ")
        val punctuation = PunctuationSuggestions.newPunctuationSuggestions(arrayOf("!"))
        latinIME.mInputLogic.setSuggestedWords(punctuation)
        latinIME.pickSuggestionManually(punctuation.getInfo(0))
        idle()
        assertEquals("hi! ", ShadowInputMethodService.text)
        delete()

        assertEquals("hi !", ShadowInputMethodService.text)
        assertTrue(log.deletes.isEmpty(), "reverting a punctuation swap removes no characters")
    }

    @Test fun backspaceInComposingWordLogsComposingCount() {
        startField(InputType.TYPE_CLASS_TEXT)
        input("hel")
        delete()

        val delete = log.deletes.single()
        assertEquals("composing", delete.kind)
        assertEquals(1, delete.count)
        assertEquals("he", ShadowInputMethodService.text)
    }

    @Test fun backspaceInCommittedTextLogsCodePointCount() {
        startField(InputType.TYPE_CLASS_TEXT)
        setFieldText("a😀")
        delete()

        val delete = log.deletes.single()
        assertEquals("committed", delete.kind)
        assertEquals(1, delete.count, "the emoji is one code point, not two Java chars")
        assertEquals("a", ShadowInputMethodService.text)
    }

    @Test fun backspaceInSelectionLogsCodePointCount() {
        startField(InputType.TYPE_CLASS_TEXT)
        setFieldText("a😀b")
        assertTrue(latinIME.mInputLogic.mConnection.setSelection(1, 3))
        delete()

        val delete = log.deletes.single()
        assertEquals("selection", delete.kind)
        assertEquals(1, delete.count, "the selected emoji is one code point")
        assertEquals("ab", ShadowInputMethodService.text)
    }

    @Test fun deleteWordLogsWordCount() {
        startField(InputType.TYPE_CLASS_TEXT)
        setFieldText("hello world")
        deleteWord()

        val delete = log.deletes.single()
        assertEquals("word", delete.kind)
        assertEquals(5, delete.count)
        assertEquals("hello ", ShadowInputMethodService.text)
    }

    @Test fun deleteSwipeLogsWordCount() {
        startField(InputType.TYPE_CLASS_TEXT)
        setFieldText("a😀b")
        latinIME.mKeyboardActionListener.onMoveDeletePointer(-1)
        val selected = ShadowInputMethodService.selectedText
        assertTrue(selected.isNotEmpty())
        val expected = selected.codePointCount(0, selected.length)
        latinIME.mKeyboardActionListener.onUpWithDeletePointerActive()
        idle()

        val delete = log.deletes.single()
        assertEquals("word", delete.kind)
        assertEquals(expected, delete.count)
    }

    @Test fun repeatedBackspacesEachWriteARow() {
        startField(InputType.TYPE_CLASS_TEXT)
        setFieldText("ab")
        delete()
        delete()

        // Restarting suggestions after the first delete makes the remaining word
        // composing, so the second repeat deletion removes composing letters.
        assertEquals(
            listOf("committed" to 1, "composing" to 1),
            log.deletes.map { it.kind to it.count }
        )
        assertEquals("", ShadowInputMethodService.text)
    }

    @Test fun recordsThePredictionStripShowingWhenAWordBegan() {
        startField(InputType.TYPE_CLASS_TEXT)
        showPredictions(listOf("hello", "help"))
        input("hel")
        input(" ")

        val commit = log.commits.single()
        assertEquals("hel", commit.typedText)
        assertEquals(listOf("hello", "help"), commit.predicted)
    }

    @Test fun typingAfterACommitWithPredictionOffLogsNoPrediction() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_BIGRAM_PREDICTIONS, false) }
        startField(InputType.TYPE_CLASS_TEXT)
        input("hel")
        input(" ")
        input("lo")
        input(" ")

        assertEquals(2, log.commits.size)
        assertEquals(emptyList(), log.commits[0].predicted)
        assertEquals(emptyList(), log.commits[1].predicted)
    }

    @Test fun predictionIsNotReusedByTheNextWord() {
        startField(InputType.TYPE_CLASS_TEXT)
        showPredictions(listOf("hello", "help"))
        input("hel")
        input(" ")
        latinIME.mInputLogic.setSuggestedWords(SuggestedWords.emptyInstance)
        input("lo")
        input(" ")

        assertEquals(2, log.commits.size)
        assertEquals(listOf("hello", "help"), log.commits[0].predicted)
        assertEquals(emptyList(), log.commits[1].predicted)
    }

    @Test fun pickingPredictionBeforeTypingLogsTheStrip() {
        startField(InputType.TYPE_CLASS_TEXT)
        val predictions = showPredictions(listOf("hello", "help"))
        latinIME.pickSuggestionManually(predictions[0])
        idle()

        val commit = log.commits.single()
        assertEquals("", commit.typedText)
        assertEquals("hello", commit.committedText)
        assertEquals(listOf("hello", "help"), commit.predicted)
    }

    @Test fun resumedWordLogsNoPrediction() {
        startField(InputType.TYPE_CLASS_TEXT)
        showPredictions(listOf("hello", "help"))
        input("hello")
        input(" ")
        delete()
        input(" ")

        assertEquals(2, log.commits.size)
        assertEquals(listOf("hello", "help"), log.commits[0].predicted)
        assertEquals(emptyList(), log.commits[1].predicted)
    }

    @Test fun stalePredictionIsNotReusedBeforeTheDelayedUpdate() {
        startField(InputType.TYPE_CLASS_TEXT)
        showPredictions(listOf("hello", "help"))
        input("hel")
        input(" ")
        // The delayed suggestion update has not shown a new strip yet.
        input("lo")
        input(" ")
        showPredictions(listOf("world", "word"))
        input("wor")
        input(" ")

        assertEquals(3, log.commits.size)
        assertEquals(listOf("hello", "help"), log.commits[0].predicted)
        assertEquals(emptyList(), log.commits[1].predicted)
        assertEquals(listOf("world", "word"), log.commits[2].predicted)
    }

    @Test fun typedEntryInPredictionListIsNotLogged() {
        startField(InputType.TYPE_CLASS_TEXT)
        val dictionary = Dictionary.PhonyDictionary("null")
        val typed = SuggestedWordInfo("hel", "", 0, SuggestedWordInfo.KIND_TYPED, dictionary, 0, 0)
        val prediction = SuggestedWordInfo("hello", "", 0, SuggestedWordInfo.KIND_PREDICTION, dictionary, 0, 0)
        val suggestions = SuggestedWords(
            arrayListOf(typed, prediction),
            null,
            typed,
            false,
            false,
            false,
            InputStyle.PREDICTION,
            SuggestedWords.NOT_A_SEQUENCE_NUMBER
        )
        latinIME.mInputLogic.setSuggestedWords(suggestions)
        input("lo")
        input(" ")

        assertEquals(listOf("hello"), log.commits.single().predicted)
    }

    @Test fun outdatedPredictionListIsNotLogged() {
        startField(InputType.TYPE_CLASS_TEXT)
        val dictionary = Dictionary.PhonyDictionary("null")
        val typed = SuggestedWordInfo("hel", "", 0, SuggestedWordInfo.KIND_TYPED, dictionary, 0, 0)
        val prediction = SuggestedWordInfo("hello", "", 0, SuggestedWordInfo.KIND_PREDICTION, dictionary, 0, 0)
        val outdated = SuggestedWords(
            arrayListOf(typed, prediction),
            null,
            typed,
            false,
            false,
            true,
            InputStyle.PREDICTION,
            SuggestedWords.NOT_A_SEQUENCE_NUMBER
        )
        latinIME.mInputLogic.setSuggestedWords(outdated)
        input("lo")
        input(" ")

        assertEquals(emptyList(), log.commits.single().predicted)
    }

    @Test fun gestureWordLogsThePredictionStripShownAtGestureStart() {
        startField(InputType.TYPE_CLASS_TEXT)
        showPredictions(listOf("hello", "help"))
        latinIME.mInputLogic.onStartBatchInput(
            Settings.getValues(),
            KeyboardSwitcher.getInstance(),
            latinIME.mHandler
        )
        val dictionary = Dictionary.PhonyDictionary("null")
        val info = SuggestedWordInfo("hello", "", 0, SuggestedWordInfo.KIND_CORRECTION, dictionary, 0, 0)
        val suggestions = SuggestedWords(
            arrayListOf(info),
            null,
            info,
            true,
            false,
            false,
            InputStyle.TAIL_BATCH,
            SuggestedWords.NOT_A_SEQUENCE_NUMBER
        )
        latinIME.mInputLogic.onUpdateTailBatchInputCompleted(
            Settings.getValues(),
            suggestions,
            KeyboardSwitcher.getInstance()
        )
        input(" ")

        val commit = log.commits.single()
        assertEquals("hello", commit.committedText)
        assertEquals(listOf("hello", "help"), commit.predicted)
    }

    @Test fun ordinaryFieldRecordsLettersWithTheirOffsets() {
        startField(InputType.TYPE_CLASS_TEXT)
        input("hi")

        assertEquals(listOf("h", "i"), log.letters.map { it.letter })
        log.letters.forEach { letter ->
            assertEquals(-0.25f, letter.xOffset, 0.05f)
            assertEquals(-0.25f, letter.yOffset, 0.05f)
        }
    }

    @Test fun switchOffWritesNothing() {
        startField(InputType.TYPE_CLASS_TEXT, enabled = false)
        input("hello")
        delete()
        input(" ")
        delete()

        assertTrue(log.isEmpty)
    }

    @Test fun passwordFieldWritesNothing() {
        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        input("secret")
        delete()

        assertTrue(log.isEmpty)
    }

    @Test fun emailFieldWritesNothing() {
        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        input("me")
        input(" ")
        delete()

        assertTrue(log.isEmpty)
    }

    @Test fun urlFieldWritesNothing() {
        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        input("example")
        input(" ")
        delete()

        assertTrue(log.isEmpty)
    }

    @Test fun noPersonalizedLearningFieldWritesNothing() {
        startField(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        input("hello")
        delete()

        assertTrue(log.isEmpty)
    }

    @Test fun incognitoWritesNothing() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, true) }
        startField(InputType.TYPE_CLASS_TEXT)
        input("hello")
        delete()

        assertTrue(log.isEmpty)
    }

    @Test fun loggedPredictionLeavesOutModelWordsWithModelOn() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_USE_ENGLISH_MODEL, true) }
        startField(InputType.TYPE_CLASS_TEXT)
        val facilitator = FakeFacilitator().apply {
            nextResults = results(
                suggestion("next", 199, Dictionary.TYPE_MODEL),
                suggestion("end", 198, Dictionary.TYPE_MODEL),
                suggestion("next", 250, Dictionary.TYPE_USER_HISTORY),
                suggestion("first", 240, Dictionary.TYPE_USER_HISTORY),
                suggestion("same", 184, Dictionary.TYPE_MAIN),
            )
        }
        latinIME.mInputLogic.setSuggestedWords(predictionStrip(facilitator))
        input("hel")
        input(" ")

        assertEquals(listOf("next", "first", "same"), log.commits.single().predicted)
    }

    @Test fun sharedPredictionStaysAtHeliBoardsPosition() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_USE_ENGLISH_MODEL, true) }
        startField(InputType.TYPE_CLASS_TEXT)
        val facilitator = FakeFacilitator().apply {
            nextResults = results(
                suggestion("other", 199, Dictionary.TYPE_MODEL),
                suggestion("shared", 198, Dictionary.TYPE_MODEL),
                suggestion("first", 250, Dictionary.TYPE_USER_HISTORY),
                suggestion("shared", 240, Dictionary.TYPE_USER_HISTORY),
                suggestion("same", 184, Dictionary.TYPE_MAIN),
            )
        }
        latinIME.mInputLogic.setSuggestedWords(predictionStrip(facilitator))
        input("hel")
        input(" ")

        assertEquals(listOf("first", "shared", "same"), log.commits.single().predicted)
    }

    @Test fun pickingAPredictionLogsHeliBoardOwnPredictions() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_USE_ENGLISH_MODEL, true) }
        startField(InputType.TYPE_CLASS_TEXT)
        val facilitator = FakeFacilitator().apply {
            nextResults = results(
                suggestion("next", 199, Dictionary.TYPE_MODEL),
                suggestion("end", 198, Dictionary.TYPE_MODEL),
                suggestion("first", 250, Dictionary.TYPE_USER_HISTORY),
                suggestion("same", 184, Dictionary.TYPE_MAIN),
            )
        }
        val predictions = predictionStrip(facilitator)
        latinIME.mInputLogic.setSuggestedWords(predictions)
        latinIME.pickSuggestionManually(predictions.getInfo(0))
        idle()

        val commit = log.commits.single()
        assertEquals("next", commit.committedText)
        assertEquals(listOf("first", "same"), commit.predicted)
    }

    @Test fun modelOffKeepsHeliBoardPredictionsAndSkipsModelEntries() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_USE_ENGLISH_MODEL, false) }
        startField(InputType.TYPE_CLASS_TEXT)
        val plain = FakeFacilitator().apply {
            nextResults = results(
                suggestion("first", 250, Dictionary.TYPE_USER_HISTORY),
                suggestion("same", 184, Dictionary.TYPE_MAIN),
            )
        }
        latinIME.mInputLogic.setSuggestedWords(predictionStrip(plain))
        input("hel")
        input(" ")
        assertEquals(listOf("first", "same"), log.commits.single().predicted)

        val mixed = FakeFacilitator().apply {
            nextResults = results(
                suggestion("end", 199, Dictionary.TYPE_MODEL),
                suggestion("first", 250, Dictionary.TYPE_USER_HISTORY),
                suggestion("same", 184, Dictionary.TYPE_MAIN),
            )
        }
        latinIME.mInputLogic.setSuggestedWords(predictionStrip(mixed))
        input("hel")
        input(" ")

        assertEquals(2, log.commits.size)
        assertEquals(listOf("first", "same"), log.commits[1].predicted)
    }

    private fun suggestion(word: String, score: Int, dictType: String) = SuggestedWordInfo(
        word,
        "",
        score,
        SuggestedWordInfo.KIND_PREDICTION,
        Dictionary.PhonyDictionary(dictType),
        SuggestedWordInfo.NOT_AN_INDEX,
        SuggestedWordInfo.NOT_A_CONFIDENCE,
    )

    private fun results(vararg suggestions: SuggestedWordInfo) =
        SuggestionResults(18, NgramContext.EMPTY_PREV_WORDS_INFO, false).apply { addAll(suggestions) }

    private fun predictionStrip(facilitator: FakeFacilitator): SuggestedWords {
        val composer = WordComposer()
        composer.adviseCapitalizedModeBeforeFetchingSuggestions(CapsMode.OFF)
        val keyboard = requireNotNull(KeyboardSwitcher.getInstance().keyboard) { "no keyboard" }
        val suggest = Suggest(facilitator, latinIME)
        suggest.setAutoCorrectionThreshold(Settings.getValues().mAutoCorrectionThreshold)
        suggest.clearNextWordSuggestionsCache()
        return suggest.getSuggestedWords(
            composer,
            null,
            NgramContext.EMPTY_PREV_WORDS_INFO,
            keyboard,
            Settings.getValues().mSettingsValuesForSuggestion,
            Settings.getValues().mAutoCorrectEnabled,
            InputStyle.NONE,
            0,
        )
    }

    private class FakeFacilitator : DictionaryFacilitator {
        var nextResults: SuggestionResults =
            SuggestionResults(18, NgramContext.EMPTY_PREV_WORDS_INFO, false)

        override fun isForLocale(locale: Locale?): Boolean = true
        override fun onStartInput() {}
        override fun onFinishInput() {}
        override fun isActive(): Boolean = true
        override fun getMainLocale(): Locale = Locale.ENGLISH
        override fun getCurrentLocale(): Locale = Locale.ENGLISH
        override fun usesSameSettings(
            locales: MutableList<Locale>,
            contacts: Boolean,
            apps: Boolean,
            personalization: Boolean,
        ): Boolean = true
        override fun resetDictionaries(
            context: Context,
            newLocale: Locale,
            useContactsDict: Boolean,
            useAppsDict: Boolean,
            usePersonalizedDicts: Boolean,
            forceReloadMainDictionary: Boolean,
            dictNamePrefix: String,
            listener: DictionaryFacilitator.DictionaryInitializationListener?,
        ) {}
        override fun removeWord(word: String) {}
        override fun closeDictionaries() {}
        override fun hasAtLeastOneInitializedMainDictionary(): Boolean = true
        override fun hasAtLeastOneUninitializedMainDictionary(): Boolean = false
        override fun waitForLoadingMainDictionaries(timeout: Long, unit: TimeUnit) {}
        override fun addToUserHistory(
            suggestion: String,
            wasAutoCapitalized: Boolean,
            ngramContext: NgramContext,
            timeStampInSeconds: Long,
            blockPotentiallyOffensive: Boolean,
        ) {}
        override fun adjustConfidences(word: String, wasAutoCapitalized: Boolean) {}
        override fun localesAndConfidences(): String? = null
        override fun unlearnFromUserHistory(
            word: String,
            ngramContext: NgramContext,
            timeStampInSeconds: Long,
            event: DictionaryFacilitator.UnlearnEvent,
        ) {}
        override fun getSuggestionResults(
            composedData: ComposedData,
            ngramContext: NgramContext,
            keyboard: Keyboard,
            settingsValuesForSuggestion: SettingsValuesForSuggestion,
            sessionId: Int,
            inputStyle: InputStyle,
        ): SuggestionResults = nextResults
        override fun isValidSpellingWord(word: String): Boolean = true
        override fun isValidSuggestionWord(word: String): Boolean = true
        override fun clearUserHistoryDictionary(context: Context) {}
        override fun getDictionaryStats(context: Context): List<DictionaryStats> = emptyList()
    }
}
