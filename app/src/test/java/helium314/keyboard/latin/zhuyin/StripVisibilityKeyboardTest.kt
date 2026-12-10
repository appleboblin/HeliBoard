// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import android.app.Activity
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.isVisible
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.ShadowFacilitator2
import helium314.keyboard.latin.ShadowHandler
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.LocaleUtils.constructLocale
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.mainLayoutNameOrQwerty
import helium314.keyboard.latin.utils.prefs
import io.github.appleboblin.zhuyin.InMemoryUserDictionaryStore
import io.github.appleboblin.zhuyin.ZhuyinLexicon
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The strip's real hide and show paths (open the emoji view, then close it),
 * through LatinIME and the controller. A field holding [FIELD_TEXT] and a
 * reading with candidates must never reach the visibility lines.
 */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowLocaleManagerCompat::class,
    ShadowInputMethodManager2::class,
    ShadowInputMethodService::class,
    ShadowHandler::class,
    ShadowFacilitator2::class,
])
class StripVisibilityKeyboardTest {
    private companion object {
        const val FIELD_TEXT = "SECRET"
        val CANDIDATES = listOf("你", "妳", "擬")
        const val READING = "ㄋㄧˇ"
    }

    private class FakeLexicon(
        private val readings: Map<String, List<String>>
    ) : ZhuyinLexicon {
        override fun candidates(reading: String): List<String>? = readings[reading]

        override fun prefixCandidates(prefix: String, limit: Int): List<String> = emptyList()

        override fun isLegalBaseSyllable(syllable: String): Boolean = false

        override fun nextWords(previous: String): List<String> = emptyList()
    }

    private val zhuyinSubtype = SubtypeSettings
        .getResourceSubtypesForLocale("zh-TW".constructLocale())
        .first { it.mainLayoutNameOrQwerty() == "zhuyin" }

    private val latinIME = Robolectric.setupService(LatinIME::class.java)

    private var activityController: ActivityController<Activity>? = null

    @Before fun installFakeEngine() {
        ShadowLog.setupLogging()
        ShadowLog.clear()
        StripVisibility.reset()
        StripVisibility.debugBuildForTesting = true
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf(
                    "ㄋ" to listOf("呢"),
                    "ㄋㄧ" to listOf("尼"),
                    READING to CANDIDATES
                )
            ),
            InMemoryUserDictionaryStore()
        )
    }

    @After fun reset() {
        activityController?.let {
            it.get().findViewById<ViewGroup>(android.R.id.content).removeAllViews()
            it.pause().stop().destroy()
        }
        activityController = null
        RuntimeEnvironment.setQualifiers("+port")
        ShadowInputMethodService.reset()
        latinIME.prefs().edit { clear() }
        SubtypeSettings.reloadEnabledSubtypes(latinIME)
        ZhuyinEngine.resetForTesting()
        StripVisibility.reset()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /**
     * Robolectric's input views are not in a window by default, and
     * `onVisibilityChanged` only runs for attached views.
     */
    private fun attachToWindow(view: View) {
        (view.parent as? ViewGroup)?.removeView(view)
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        controller.get().setContentView(view)
        activityController = controller
        idle()
    }

    private fun createInputView(): View {
        val inputView = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        latinIME.setInputView(inputView)
        return inputView
    }

    private fun startZhuyin(fieldText: String = "") {
        ShadowInputMethodService.reset()
        ShadowInputMethodService.text = fieldText
        ShadowInputMethodService.selectionStart = fieldText.length
        ShadowInputMethodService.selectionEnd = fieldText.length
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        latinIME.mHandler.onStartInput(editorInfo, false)
        latinIME.mHandler.onStartInputView(editorInfo, false)
        idle()
        latinIME.switchToSubtype(zhuyinSubtype)
        idle()
    }

    private fun type(reading: String) {
        reading.forEach { symbol ->
            latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(symbol.code))
            idle()
        }
    }

    private fun toggleEmoji() {
        latinIME.onEvent(
            Event.createSoftwareKeypressEvent(
                KeyCode.EMOJI,
                0,
                Constants.NOT_A_COORDINATE,
                Constants.NOT_A_COORDINATE,
                false
            )
        )
        idle()
    }

    private fun lines() = ShadowLog.getLogsForTag(StripVisibility.TAG).map { it.msg }

    private fun stripWords(inputView: View): List<String> {
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        val list = strip.findViewById<android.view.ViewGroup>(R.id.suggestions_strip)
        return (0 until list.childCount).map { list.getChildAt(it) }
            .filterIsInstance<TextView>()
            .filter { it.text.isNotEmpty() }
            .map { it.text.toString() }
    }

    @Test fun openingAndClosingEmojiLogTheHideAndTheShow() {
        val inputView = createInputView()
        startZhuyin(FIELD_TEXT)
        type(READING)
        // The open reading always shows the arrow, which takes room from the row.
        val row = stripWords(inputView)
        assertEquals(CANDIDATES.take(row.size), row)
        assertTrue(row.isNotEmpty())
        assertNotNull(inputView.findViewById<View>(R.id.zhuyin_more_key))

        ShadowLog.clear()
        toggleEmoji()

        val hidden = lines()
        val emojiLog = hidden.firstOrNull { it.startsWith("setEmojiKeyboard: ") }
        assertNotNull(emojiLog, hidden.toString())
        assertTrue(emojiLog.contains("strip=gone"), emojiLog)
        assertTrue(emojiLog.contains("keyboard=EMOJI"), emojiLog)
        assertTrue(emojiLog.contains("toolbar="), emojiLog)
        assertTrue(emojiLog.contains("locked="), emojiLog)
        assertTrue(emojiLog.contains("package="), emojiLog)
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        assertFalse(strip.isVisible)

        toggleEmoji()

        val shown = lines()
        val keyboardLog = shown.firstOrNull {
            it.startsWith("setMainKeyboardFrame: ") && it.contains("strip=visible")
        }
        assertNotNull(keyboardLog, shown.toString())
        assertTrue(keyboardLog.contains("keyboard=OTHER"), keyboardLog)
        assertTrue(strip.isVisible)

        (hidden + shown).forEach { line ->
            (listOf(FIELD_TEXT, READING) + CANDIDATES).forEach { text ->
                assertFalse(line.contains(text), "'$text' in '$line'")
            }
        }
    }

    @Test fun showingTheToolbarLogsTheHiddenSuggestionsStrip() {
        val inputView = createInputView()
        startZhuyin(FIELD_TEXT)
        type(READING)
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        val suggestions = strip.findViewById<android.view.ViewGroup>(R.id.suggestions_strip)
        assertTrue(suggestions.isVisible)

        ShadowLog.clear()
        strip.setToolbarVisibility(true)

        val shown = lines()
        val toolbarLog = shown.firstOrNull { it.startsWith("setToolbarVisibility: ") }
        assertNotNull(toolbarLog, shown.toString())
        assertTrue(toolbarLog.contains("strip=visible"), toolbarLog)
        assertTrue(toolbarLog.contains("suggestions=gone"), toolbarLog)
        assertTrue(toolbarLog.contains("toolbarShowing=true"), toolbarLog)
        assertTrue(toolbarLog.contains("keyboard="), toolbarLog)
        assertFalse(suggestions.isVisible)

        strip.setToolbarVisibility(false)

        val hidden = lines()
        val backLog = hidden.lastOrNull { it.startsWith("setToolbarVisibility: ") }
        assertNotNull(backLog, hidden.toString())
        assertTrue(backLog.contains("suggestions=visible"), backLog)
        assertTrue(backLog.contains("toolbarShowing=false"), backLog)
        assertTrue(suggestions.isVisible)

        (shown + hidden).forEach { line ->
            (listOf(FIELD_TEXT, READING) + CANDIDATES).forEach { text ->
                assertFalse(line.contains(text), "'$text' in '$line'")
            }
        }
    }

    @Test fun hidingTheStripItselfLogsTheCopiedSuggestionsVisibility() {
        val inputView = createInputView()
        startZhuyin(FIELD_TEXT)
        type(READING)
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        val suggestions = strip.findViewById<android.view.ViewGroup>(R.id.suggestions_strip)
        assertTrue(suggestions.isVisible)
        attachToWindow(inputView)
        assertTrue(strip.isShown)

        ShadowLog.clear()
        strip.visibility = View.GONE

        val hidden = lines()
        val hiddenLog = hidden.firstOrNull { it.startsWith("onVisibilityChanged: ") }
        assertNotNull(hiddenLog, hidden.toString())
        assertTrue(hiddenLog.contains("strip=gone"), hiddenLog)
        assertTrue(hiddenLog.contains("suggestions=gone"), hiddenLog)
        assertTrue(hiddenLog.contains("toolbarShowing="), hiddenLog)
        assertFalse(suggestions.isVisible)

        strip.visibility = View.VISIBLE

        val shown = lines()
        val shownLog = shown.lastOrNull { it.startsWith("onVisibilityChanged: ") }
        assertNotNull(shownLog, shown.toString())
        assertTrue(shownLog.contains("strip=visible"), shownLog)
        assertTrue(shownLog.contains("suggestions=visible"), shownLog)
        assertTrue(suggestions.isVisible)

        (hidden + shown).forEach { line ->
            (listOf(FIELD_TEXT, READING) + CANDIDATES).forEach { text ->
                assertFalse(line.contains(text), "'$text' in '$line'")
            }
        }
    }

}
