// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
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
    ShadowKeyboardSwitcher::class,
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
            latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(char.code))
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
