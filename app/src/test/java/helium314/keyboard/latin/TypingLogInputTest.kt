// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import helium314.keyboard.latin.suggestions.SuggestedWords
import helium314.keyboard.latin.typinglog.RecordingTypingLog
import helium314.keyboard.latin.typinglog.TypingLogs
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
        input(" ")

        assertTrue(log.isEmpty)
    }

    @Test fun passwordFieldWritesNothing() {
        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        input("secret")

        assertTrue(log.isEmpty)
    }

    @Test fun emailFieldWritesNothing() {
        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        input("me")
        input(" ")

        assertTrue(log.isEmpty)
    }

    @Test fun urlFieldWritesNothing() {
        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        input("example")
        input(" ")

        assertTrue(log.isEmpty)
    }

    @Test fun noPersonalizedLearningFieldWritesNothing() {
        startField(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        input("hello")

        assertTrue(log.isEmpty)
    }

    @Test fun incognitoWritesNothing() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, true) }
        startField(InputType.TYPE_CLASS_TEXT)
        input("hello")

        assertTrue(log.isEmpty)
    }
}
