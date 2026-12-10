// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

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
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.LocaleUtils.constructLocale
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.mainLayoutNameOrQwerty
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.zhuyin.ZhuyinEngine
import helium314.keyboard.latin.zhuyin.ZHUYIN_PANEL_TAG
import io.github.appleboblin.zhuyin.InMemoryUserDictionaryStore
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The longer candidate list, driven through LatinIME with the bundled data:
 * a multi-syllable reading has more than one panel page, its near matches
 * convert only the first syllable without being learned, and Space keeps
 * moving through the whole list while the strip scrolls to the selection.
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
class ZhuyinLongerListTest {
    private companion object {
        const val STRIP_WIDTH = 240
        const val READING = "ㄨㄛˇㄇㄣˊ"
    }

    private val zhuyinSubtype = SubtypeSettings
        .getResourceSubtypesForLocale("zh-TW".constructLocale())
        .first { it.mainLayoutNameOrQwerty() == "zhuyin" }

    private val store = InMemoryUserDictionaryStore()
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val text get() = ShadowInputMethodService.text
    private val composingText get() = ShadowInputMethodService.composingText
    private val suggestions get() = latinIME.mInputLogic.mSuggestedWords

    /**
     * The bundled dictionary, so the candidate counts are the ones a typist
     * gets, but an in-memory store so the learning check is local to the test.
     */
    @Before fun installBundledLexicon() {
        ZhuyinEngine.resetForTesting()
        val bundled = ZhuyinEngine.get(latinIME.applicationContext)
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(bundled.lexicon, store)
    }

    @After fun reset() {
        ShadowInputMethodService.reset()
        latinIME.prefs().edit { clear() }
        SubtypeSettings.reloadEnabledSubtypes(latinIME)
        ZhuyinEngine.resetForTesting()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun createInputView(): View {
        val inputView = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        latinIME.setInputView(inputView)
        return inputView
    }

    private fun startZhuyin() {
        ShadowInputMethodService.reset()
        ShadowInputMethodService.currentInputType = InputType.TYPE_CLASS_TEXT
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        latinIME.mHandler.onStartInput(editorInfo, false)
        latinIME.mHandler.onStartInputView(editorInfo, false)
        latinIME.switchToSubtype(zhuyinSubtype)
        idle()
    }

    private fun type(reading: String) {
        reading.forEach { symbol ->
            latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(symbol.code))
            idle()
        }
    }

    private fun codePoint(value: Int) {
        latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(value))
        idle()
    }

    private fun stripOf(inputView: View): SuggestionStripView =
        inputView.findViewById(R.id.suggestion_strip_view)

    private fun layoutStrip(strip: SuggestionStripView, width: Int = STRIP_WIDTH) {
        strip.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        strip.layout(0, 0, width, strip.measuredHeight)
    }

    private fun stripWordViews(strip: SuggestionStripView): List<TextView> {
        val list = strip.findViewById<ViewGroup>(R.id.suggestions_strip)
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

    private fun panelOf(inputView: View): View? = inputView.findViewWithTag(ZHUYIN_PANEL_TAG)

    /** Gives the panel a phone-sized area, as the keyboard view gives it one. */
    private fun layoutPanel(inputView: View, width: Int = 1080, height: Int = 400) {
        val panel = assertNotNull(panelOf(inputView))
        panel.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        panel.layout(0, 0, width, height)
    }

    private fun panelWords(inputView: View): List<String> {
        val panel = panelOf(inputView) as? ViewGroup ?: return emptyList()
        return (0 until panel.childCount).map { panel.getChildAt(it) }
            .filterIsInstance<TextView>()
            .map { it.text.toString() }
    }

    private fun openPanel(inputView: View, strip: SuggestionStripView) {
        val arrow = assertNotNull(strip.findViewById<View>(R.id.zhuyin_more_key))
        assertTrue(arrow.isVisible, "the strip must offer the panel")
        arrow.performClick()
        idle()
        layoutPanel(inputView)
    }

    private fun panelButton(inputView: View, description: String): View? {
        val panel = panelOf(inputView) as? ViewGroup ?: return null
        fun find(view: View): View? {
            if (view.contentDescription?.toString() == description) return view
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) find(view.getChildAt(index))?.let { return it }
            }
            return null
        }
        return find(panel)
    }

    private fun clickPanelWord(inputView: View, word: String) {
        val cell = (panelOf(inputView) as? ViewGroup)?.let { panel ->
            (0 until panel.childCount).map { panel.getChildAt(it) }
                .filterIsInstance<TextView>()
                .firstOrNull { it.text.toString() == word }
        }
        assertNotNull(cell, "expected $word in the panel, got ${panelWords(inputView)}")
        cell.performClick()
        idle()
    }

    /** Turns the panel's pages until [word] shows, then taps it. */
    private fun pageToAndClick(inputView: View, word: String, width: Int = 1080) {
        repeat(30) {
            if (word in panelWords(inputView)) {
                clickPanelWord(inputView, word)
                return
            }
            val next = assertNotNull(
                panelButton(inputView, latinIME.getString(R.string.zhuyin_next_page))
            )
            assertTrue(next.isEnabled, "ran out of pages before $word")
            next.performClick()
            idle()
            layoutPanel(inputView, width = width)
        }
        error("$word never appeared in the panel: ${panelWords(inputView)}")
    }

    @Test fun aMultiSyllableReadingFillsMoreThanOnePanelPage() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type(READING)
        openPanel(inputView, strip)

        val firstPage = panelWords(inputView)
        assertTrue(firstPage.isNotEmpty(), "the panel must show candidates")
        val next = assertNotNull(
            panelButton(inputView, latinIME.getString(R.string.zhuyin_next_page))
        )
        assertTrue(next.isEnabled, "the reading must need more than one page")

        next.performClick()
        idle()
        layoutPanel(inputView)

        val secondPage = panelWords(inputView)
        assertTrue(secondPage.isNotEmpty(), "the second page must not be empty")
        assertNotEquals(firstPage, secondPage)
        assertEquals(secondPage.size, (secondPage - firstPage.toSet()).size)
        assertFalse(
            assertNotNull(
                panelButton(inputView, latinIME.getString(R.string.zhuyin_previous_page))
            ).let { !it.isEnabled }
        )
    }

    @Test fun aNearMatchConvertsTheFirstSyllableOnlyAndIsNotLearned() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type(READING)
        openPanel(inputView, strip)
        // A narrow panel shows fewer cells, so the first page stays inside the
        // groups before the near matches.
        layoutPanel(inputView, width = 200)
        assertFalse("無" in panelWords(inputView), "near matches come after the other groups")

        pageToAndClick(inputView, "無", width = 200)

        // The pick replaced only the first syllable: ㄇㄣˊ is still composing
        // and nothing has reached the field.
        assertEquals("", text)
        assertEquals("", composingText)
        val box = assertNotNull(
            inputView.findViewWithTag<TextView>(
                helium314.keyboard.latin.zhuyin.ZHUYIN_COMPOSITION_BOX_TAG
            )
        )
        assertEquals("無ㄇㄣˊ", box.text.toString())
        assertEquals("門", suggestions.getWord(0))

        codePoint(Constants.CODE_ENTER)

        assertEquals("無門", text)
        assertEquals("", composingText)
        // Only the ordinary pick of 門 was learned; the near match was not.
        assertEquals(
            listOf("ㄇㄣˊ" to "門"),
            store.getLearning().map { it.reading to it.word }
        )
    }

    @Test fun spaceCyclesPastTheStripsEntriesAndScrollsToTheSelection() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type(READING)
        val firstRow = stripWords(strip)
        assertTrue(firstRow.isNotEmpty())
        assertEquals(firstRow.first(), highlightedWord(strip))

        // More presses than the strip's first row holds, so only a menu that
        // continues the whole list can keep the selection on screen.
        repeat(8) { codePoint(Constants.CODE_SPACE) }

        val highlighted = assertNotNull(highlightedWord(strip))
        assertFalse(highlighted in firstRow, "Space must reach candidates past the first row")
        assertTrue(highlighted in stripWords(strip), "the strip must scroll to the selection")
        assertNotEquals(firstRow, stripWords(strip))
        // Space cycles candidates; it does not commit the reading.
        assertEquals("", text)
        assertEquals("", composingText)
    }
}
