// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import android.content.Context
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.isVisible
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValues
import helium314.keyboard.latin.suggestions.SuggestedWords
import helium314.keyboard.latin.suggestions.SuggestionStripViewAccessor
import helium314.keyboard.latin.utils.prefs
import io.github.appleboblin.zhuyin.InMemoryUserDictionaryStore
import io.github.appleboblin.zhuyin.ZhuyinLexicon
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The controller driven straight through its lifecycle events, with an in-memory
 * field and no LatinIME. The reading stays in the controller; only a commit
 * reaches the field.
 */
@RunWith(RobolectricTestRunner::class)
class ZhuyinControllerLifecycleTest {
    private companion object {
        const val COMPOSITION_BOX_TAG = "zhuyin_composition_box"
    }

    private class FakeLexicon(
        private val readings: Map<String, List<String>>
    ) : ZhuyinLexicon {
        override fun candidates(reading: String): List<String>? = readings[reading]

        override fun prefixCandidates(prefix: String, limit: Int): List<String> = emptyList()

        override fun isLegalBaseSyllable(syllable: String): Boolean = false

        override fun nextWords(previous: String): List<String> = emptyList()
    }

    private class RecordingStrip : SuggestionStripViewAccessor {
        var suggestions: SuggestedWords = SuggestedWords.emptyInstance
            private set

        val words: List<String> get() = suggestions.map { it.word }

        override fun setNeutralSuggestionStrip() {
            suggestions = SuggestedWords.emptyInstance
        }

        override fun setSuggestions(suggestedWords: SuggestedWords) {
            suggestions = suggestedWords
        }

        override fun showSuggestionStrip() {}
    }

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var settings: SettingsValues
    private val store = InMemoryUserDictionaryStore()
    private val engine = ZhuyinEngine.forTesting(
        FakeLexicon(
            readings = mapOf(
                "ㄋ" to listOf("呢"),
                "ㄋㄧ" to listOf("尼"),
                "ㄋㄧˇ" to listOf("你", "妳", "擬")
            )
        ),
        store
    )

    @Before fun loadSettings() {
        AccessibilityUtils.init(context)
        Settings.init(context)
        Settings.getInstance().loadSettings(context)
        settings = Settings.getValues()
    }

    /** Reloads the settings as a text field, where Zhuyin learning is on. */
    private fun useTextField(incognito: Boolean = false) {
        val editorInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            if (incognito) imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        Settings.getInstance().loadSettings(
            context,
            settings.mLocale,
            InputAttributes(editorInfo, false, context.packageName)
        )
    }

    private fun controller(field: InMemoryZhuyinField, strip: RecordingStrip) =
        ZhuyinController({ engine }, field, strip)

    private fun settingsFor(inputType: Int): SettingsValues {
        val editorInfo = EditorInfo().apply { this.inputType = inputType }
        return SettingsValues(
            context,
            context.prefs(),
            context.resources,
            InputAttributes(editorInfo, false, context.packageName)
        )
    }

    private fun type(controller: ZhuyinController, reading: String) {
        reading.forEach { symbol ->
            assertTrue(controller.handleCodeInput(codePoint(symbol.code)))
        }
    }

    private fun codePoint(codePoint: Int) = Event.createEventForCodePointFromUnknownSource(codePoint)

    private fun pick(controller: ZhuyinController, strip: RecordingStrip, word: String) {
        controller.pickSuggestion(strip.suggestions.first { it.word == word })
    }

    /** Returns whether the controller consumed the Backspace; false means HeliBoard deletes. */
    private fun pressBackspace(controller: ZhuyinController): Boolean =
        controller.handleCodeInput(
            Event.createSoftwareKeypressEvent(
                KeyCode.DELETE,
                0,
                Constants.NOT_A_COORDINATE,
                Constants.NOT_A_COORDINATE,
                false
            )
        )

    private fun learnedCount(reading: String, word: String): Int =
        store.getLearningCounts(listOf(reading))[word] ?: 0

    @Test fun aSpaceBarSwipeCommitsTheHighlightedCandidateAndKeepsZhuyinOn() {
        val field = InMemoryZhuyinField().apply { setText("abc") }
        val strip = RecordingStrip()
        val controller = controller(field, strip)
        controller.onFieldStarted(true, settings)

        type(controller, "ㄋㄧˇ")
        assertEquals("abc", field.text)
        assertEquals(listOf("你", "妳", "擬"), strip.words)

        // The swipe: commit the highlighted candidate, then move the field cursor.
        controller.onHostMovingCursor()
        assertEquals("abc你", field.text)
        assertEquals(4, field.cursor)
        field.moveCursorBy(-1)
        assertEquals(3, field.cursor)

        type(controller, "ㄋ")
        assertEquals("abc你", field.text)
        assertEquals(listOf("呢"), strip.words)
        assertTrue(controller.isActive())
    }

    @Test fun aDeleteKeySwipeCommitsTheHighlightedCandidateAndKeepsZhuyinOn() {
        val field = InMemoryZhuyinField().apply { setText("abc") }
        val strip = RecordingStrip()
        val controller = controller(field, strip)
        controller.onFieldStarted(true, settings)

        type(controller, "ㄋㄧˇ")
        controller.onHostMovingCursor()
        assertEquals("abc你", field.text)
        field.moveCursorBy(-1)

        type(controller, "ㄋ")
        assertEquals("abc你", field.text)
        assertEquals(listOf("呢"), strip.words)
        assertTrue(controller.isActive())
    }

    @Test fun aRotationRestartKeepsTheReadingAcrossANewInputView() {
        val field = InMemoryZhuyinField()
        val strip = RecordingStrip()
        val controller = controller(field, strip)
        val firstView = FrameLayout(context)
        controller.onInputViewReplaced(firstView)
        controller.onFieldStarted(true, settings)
        type(controller, "ㄋㄧˇ")
        assertTrue(controller.isComposing())

        controller.onFieldRestarted(true)

        assertEquals("", field.text)
        assertEquals(listOf("你", "妳", "擬"), strip.words)

        // Android replaced the input view. The controller draws the kept
        // reading into the new one, and Enter still commits it.
        val secondView = FrameLayout(context)
        controller.onInputViewReplaced(secondView)
        val box = assertNotNull(secondView.findViewWithTag<TextView>(COMPOSITION_BOX_TAG))
        assertTrue(box.isVisible)
        assertEquals("ㄋㄧˇ", box.text.toString())
        assertTrue(controller.handleCodeInput(codePoint(Constants.CODE_ENTER)))
        assertEquals("你", field.text)
        assertEquals(1, field.cursor)
    }

    @Test fun aPlainRestartCommitsTheReadingAndKeepsZhuyinOn() {
        val field = InMemoryZhuyinField()
        val strip = RecordingStrip()
        val controller = controller(field, strip)
        controller.onFieldStarted(true, settings)
        type(controller, "ㄋㄧˇ")
        assertEquals("", field.text)

        controller.onFieldRestarted(false)

        assertEquals("你", field.text)
        assertEquals(1, field.cursor)
        assertTrue(controller.isActive())
        assertEquals(emptyList(), strip.words)

        type(controller, "ㄋ")
        assertEquals("你", field.text)
        assertEquals(listOf("呢"), strip.words)
    }

    @Test fun aFieldWithoutZhuyinLeavesTheKeysToTheHost() {
        val field = InMemoryZhuyinField()
        val strip = RecordingStrip()
        val controller = controller(field, strip)

        controller.onFieldStarted(false, settings)

        assertFalse(controller.isActive())
        assertFalse(controller.isComposing())
        assertFalse(controller.handleCodeInput(codePoint('ㄋ'.code)))
        assertEquals("", field.text)
        assertEquals(emptyList(), strip.words)
    }

    @Test fun aPasswordFieldKeepsTheReadingOutOfTalkBack() {
        val field = InMemoryZhuyinField()
        val strip = RecordingStrip()
        val controller = controller(field, strip)
        val view = FrameLayout(context)
        controller.onInputViewReplaced(view)
        controller.onFieldStarted(
            true,
            settingsFor(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        )

        type(controller, "ㄋ")

        val box = assertNotNull(view.findViewWithTag<TextView>(COMPOSITION_BOX_TAG))
        assertEquals("Composing", box.contentDescription)
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_NONE, box.accessibilityLiveRegion)
    }

    @Test fun aNormalFieldStillDescribesTheReadingForTalkBack() {
        val field = InMemoryZhuyinField()
        val strip = RecordingStrip()
        val controller = controller(field, strip)
        val view = FrameLayout(context)
        controller.onInputViewReplaced(view)
        controller.onFieldStarted(true, settings)

        type(controller, "ㄋ")

        val box = assertNotNull(view.findViewWithTag<TextView>(COMPOSITION_BOX_TAG))
        assertEquals(
            context.getString(R.string.zhuyin_composition_box_description, "ㄋ"),
            box.contentDescription
        )
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, box.accessibilityLiveRegion)
    }

    @Test fun theCompositionBoxUsesTheNewColoursAfterAThemeChange() {
        val field = InMemoryZhuyinField()
        val strip = RecordingStrip()
        val controller = controller(field, strip)
        val firstView = FrameLayout(context)
        controller.onInputViewReplaced(firstView)
        controller.onFieldStarted(true, settings)
        type(controller, "ㄋㄧˇ")

        val firstBox = assertNotNull(firstView.findViewWithTag<TextView>(COMPOSITION_BOX_TAG))
        assertEquals(
            Settings.getValues().mColors.get(ColorType.SUGGESTED_WORD),
            firstBox.currentTextColor
        )

        // The theme changes and the keyboard reloads its settings, then Android
        // replaces the input view because the theme rebuilds it.
        context.prefs().edit { putString(Settings.PREF_THEME_COLORS, KeyboardTheme.THEME_DARK) }
        Settings.getInstance().loadSettings(context, settings.mLocale, settings.mInputAttributes)
        val newColor = Settings.getValues().mColors.get(ColorType.SUGGESTED_WORD)
        assertNotEquals(firstBox.currentTextColor, newColor)

        val secondView = FrameLayout(context)
        controller.onInputViewReplaced(secondView)

        val secondBox = assertNotNull(secondView.findViewWithTag<TextView>(COMPOSITION_BOX_TAG))
        assertEquals(newColor, secondBox.currentTextColor)
        assertEquals("ㄋㄧˇ", secondBox.text.toString())
    }

    @Test fun aBackspaceRightAfterAPickUnlearnsIt() {
        useTextField()
        val field = InMemoryZhuyinField()
        val strip = RecordingStrip()
        val controller = controller(field, strip)
        controller.onFieldStarted(true, Settings.getValues())

        type(controller, "ㄋㄧˇ")
        pick(controller, strip, "妳")
        assertEquals("妳", field.text)
        assertEquals(1, learnedCount("ㄋㄧˇ", "妳"))

        assertFalse(pressBackspace(controller))

        assertEquals(0, learnedCount("ㄋㄧˇ", "妳"))
    }

    @Test fun aBackspaceUnlearnsOneCountOfTwoPicks() {
        useTextField()
        val field = InMemoryZhuyinField()
        val strip = RecordingStrip()
        val controller = controller(field, strip)
        controller.onFieldStarted(true, Settings.getValues())

        type(controller, "ㄋㄧˇ")
        pick(controller, strip, "妳")
        type(controller, "ㄋㄧˇ")
        pick(controller, strip, "妳")
        assertEquals("妳妳", field.text)
        assertEquals(2, learnedCount("ㄋㄧˇ", "妳"))

        assertFalse(pressBackspace(controller))

        assertEquals(1, learnedCount("ㄋㄧˇ", "妳"))
    }

    @Test fun aBackspaceAfterAPunctuationKeepsThePickLearned() {
        useTextField()
        val field = InMemoryZhuyinField()
        val strip = RecordingStrip()
        val controller = controller(field, strip)
        controller.onFieldStarted(true, Settings.getValues())

        type(controller, "ㄋㄧˇ")
        pick(controller, strip, "妳")
        assertFalse(controller.handleCodeInput(codePoint('，'.code)))
        // HeliBoard types the literal after the controller finishes its reading.
        field.commit("，")
        assertEquals("妳，", field.text)

        assertFalse(pressBackspace(controller))
        field.deleteBeforeCursor()

        assertEquals("妳", field.text)
        assertEquals(1, learnedCount("ㄋㄧˇ", "妳"))
    }

    @Test fun aCursorMoveBetweenThePickAndBackspaceKeepsItLearned() {
        useTextField()
        val field = InMemoryZhuyinField()
        val strip = RecordingStrip()
        val controller = controller(field, strip)
        controller.onFieldStarted(true, Settings.getValues())

        type(controller, "ㄋㄧˇ")
        pick(controller, strip, "妳")
        controller.onCursorMoved()

        assertFalse(pressBackspace(controller))

        assertEquals(1, learnedCount("ㄋㄧˇ", "妳"))
    }

    @Test fun aHostTypedSpaceBetweenThePickAndBackspaceKeepsItLearned() {
        useTextField()
        val field = InMemoryZhuyinField()
        val strip = RecordingStrip()
        val controller = controller(field, strip)
        controller.onFieldStarted(true, Settings.getValues())

        type(controller, "ㄋㄧˇ")
        pick(controller, strip, "妳")
        assertFalse(controller.handleCodeInput(codePoint(Constants.CODE_SPACE)))
        field.commit(" ")

        assertFalse(pressBackspace(controller))
        field.deleteBeforeCursor()

        assertEquals("妳", field.text)
        assertEquals(1, learnedCount("ㄋㄧˇ", "妳"))
    }

    @Test fun aFieldRestartBetweenThePickAndBackspaceKeepsItLearned() {
        useTextField()
        val field = InMemoryZhuyinField()
        val strip = RecordingStrip()
        val controller = controller(field, strip)
        controller.onFieldStarted(true, Settings.getValues())

        type(controller, "ㄋㄧˇ")
        pick(controller, strip, "妳")
        controller.onFieldRestarted(true)

        assertFalse(pressBackspace(controller))

        assertEquals(1, learnedCount("ㄋㄧˇ", "妳"))
    }

    @Test fun anIncognitoFieldLeavesNothingToUnlearn() {
        useTextField(incognito = true)
        val field = InMemoryZhuyinField()
        val strip = RecordingStrip()
        val controller = controller(field, strip)
        controller.onFieldStarted(true, Settings.getValues())

        type(controller, "ㄋㄧˇ")
        pick(controller, strip, "妳")

        assertFalse(pressBackspace(controller))

        assertEquals(0, learnedCount("ㄋㄧˇ", "妳"))
    }
}
