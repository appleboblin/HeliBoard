// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.res.Configuration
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
import helium314.keyboard.keyboard.MainKeyboardView
import helium314.keyboard.latin.common.LocaleUtils.constructLocale
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.mainLayoutNameOrQwerty
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.zhuyin.ZhuyinEngine
import io.github.appleboblin.zhuyin.InMemoryUserDictionaryStore
import io.github.appleboblin.zhuyin.ZhuyinLexicon
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Zhuyin candidate panel, driven through LatinIME and the field shadow.
 * The strip and the panel together must show every candidate once, with the
 * panel continuing after the strip's row.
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
class ZhuyinPanelTest {
    private companion object {
        const val PANEL_TAG = "zhuyin_panel"
        const val STRIP_WIDTH = 240
    }

    private class FakeLexicon(
        private val readings: Map<String, List<String>>
    ) : ZhuyinLexicon {
        override fun candidates(reading: String): List<String>? = readings[reading]

        override fun prefixCandidates(prefix: String, limit: Int): List<String> = emptyList()

        override fun isLegalBaseSyllable(syllable: String): Boolean = false

        override fun nextWords(previous: String): List<String> = emptyList()
    }

    private val sixCandidates = listOf("你", "妳", "擬", "旎", "薿", "伱")
    private val zhuyinSubtype = SubtypeSettings
        .getResourceSubtypesForLocale("zh-TW".constructLocale())
        .first { it.mainLayoutNameOrQwerty() == "zhuyin" }
    private val englishSubtype = SubtypeSettings
        .getResourceSubtypesForLocale("en-US".constructLocale())
        .first { it.mainLayoutNameOrQwerty() == "qwerty" }

    private val store = InMemoryUserDictionaryStore()
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val text get() = ShadowInputMethodService.text
    private val composingText get() = ShadowInputMethodService.composingText
    private val suggestions get() = latinIME.mInputLogic.mSuggestedWords

    @Before fun installFakeEngine() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = mapOf("ㄋㄧˇ" to sixCandidates)),
            store
        )
    }

    @After fun reset() {
        RuntimeEnvironment.setQualifiers("+port")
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

    /** Rotates and restarts input, returning the input view rebuilt for the new orientation. */
    private fun rotateAndRestart(qualifiers: String = "+land"): View {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val configuration = Configuration(latinIME.resources.configuration)
        latinIME.onConfigurationChanged(configuration)
        val newInputView = createInputView()
        startInput()
        return newInputView
    }

    private fun type(reading: String) {
        reading.forEach { symbol ->
            latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(symbol.code))
            idle()
        }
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

    private fun stripWords(strip: SuggestionStripView): List<String> {
        val list = strip.findViewById<ViewGroup>(R.id.suggestions_strip)
        return (0 until list.childCount).map { list.getChildAt(it) }
            .filterIsInstance<TextView>()
            .filter { it.text.isNotEmpty() }
            .map { it.text.toString() }
    }

    private fun panelOf(inputView: View): View? = inputView.findViewWithTag(PANEL_TAG)

    /** Gives the panel a phone-sized area, as the keyboard view gives it one. */
    private fun layoutPanel(inputView: View, width: Int = 1080, height: Int = 400) {
        val panel = assertNotNull(panelOf(inputView)) as View
        panel.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        panel.layout(0, 0, width, height)
    }

    private fun panelCells(inputView: View): List<TextView> {
        val panel = panelOf(inputView) as? ViewGroup ?: return emptyList()
        return (0 until panel.childCount).map { panel.getChildAt(it) }
            .filterIsInstance<TextView>()
    }

    private fun panelWords(inputView: View): List<String> =
        panelCells(inputView).map { it.text.toString() }

    private fun openPanel(inputView: View, strip: SuggestionStripView) {
        val arrow = assertNotNull(strip.findViewById<View>(R.id.zhuyin_more_key))
        arrow.performClick()
        idle()
        layoutPanel(inputView)
    }

    private fun clickPanelWord(inputView: View, word: String) {
        panelCells(inputView).first { it.text.toString() == word }.performClick()
        idle()
    }

    @Test fun theArrowOpensThePanelWithTheCandidatesTheStripDidNotShow() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄋㄧˇ")
        val shown = stripWords(strip)
        assertEquals(3, shown.size)

        openPanel(inputView, strip)

        val panel = assertNotNull(panelOf(inputView))
        assertTrue(panel.isVisible)
        assertEquals(sixCandidates.drop(shown.size), panelWords(inputView))
        // No candidate appears both in the strip and in the panel.
        assertEquals(sixCandidates.size, (shown + panelWords(inputView)).toSet().size)
    }

    @Test fun theArrowPointsUpWhileThePanelIsOpenAndClosesIt() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧˇ")

        openPanel(inputView, strip)
        val arrow = assertNotNull(strip.findViewById<View>(R.id.zhuyin_more_key))
        assertEquals(-90f, arrow.rotation)
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)

        arrow.performClick()
        idle()

        assertFalse(assertNotNull(panelOf(inputView)).isVisible)
        assertEquals(90f, arrow.rotation)
        assertEquals(sixCandidates, suggestions.map { it.word })
    }

    @Test fun aTapOnACellPicksThatCandidateAndAFullCommitClosesThePanel() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧˇ")

        openPanel(inputView, strip)
        clickPanelWord(inputView, "薿")

        assertEquals("薿", text)
        assertEquals("", composingText)
        assertFalse(assertNotNull(panelOf(inputView)).isVisible)
        assertTrue(inputView.findViewById<View>(R.id.keyboard_view).isVisible)
    }

    @Test fun aPartialPickKeepsThePanelOpenOnTheRest() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf(
                    "ㄓㄜ" to listOf("這", "蔗", "者", "遮", "浙", "摺"),
                    "ㄓㄜˋ" to listOf("這", "蔗", "者", "遮", "浙", "摺"),
                    "ㄓㄜˋㄕˋ" to listOf("這是"),
                    "ㄕˋ" to listOf("是", "事", "市", "式", "室", "視")
                )
            ),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄓㄜˋㄕˋ")
        openPanel(inputView, strip)
        val picked = panelWords(inputView).first()
        clickPanelWord(inputView, picked)

        // The pick converts the first syllable only; the field stays empty and
        // the panel stays open on the candidates for the rest.
        assertEquals("", text)
        assertEquals("", composingText)
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)
        val secondSyllable = listOf("是", "事", "市", "式", "室", "視")
        assertEquals(secondSyllable.drop(stripWords(strip).size), panelWords(inputView))

        val secondPick = panelWords(inputView).first()
        clickPanelWord(inputView, secondPick)

        assertEquals(picked + secondPick, text)
        assertEquals("", composingText)
        assertFalse(assertNotNull(panelOf(inputView)).isVisible)
    }

    @Test fun aRotationKeepsThePanelOpenOnTheRest() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧˇ")
        val shown = stripWords(strip)
        val list = suggestions
        openPanel(inputView, strip)
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)

        val rotatedView = rotateAndRestart()
        // The rebuilt strip lays itself out at the new width, as on the phone.
        val rotatedStrip = stripOf(rotatedView)
        layoutStrip(rotatedStrip)
        rotatedStrip.setSuggestions(list, false, true)
        idle()
        layoutPanel(rotatedView)

        val panel = assertNotNull(panelOf(rotatedView))
        assertTrue(panel.isVisible)
        assertEquals(sixCandidates.drop(shown.size), panelWords(rotatedView))
        assertEquals(3, stripWords(rotatedStrip).size)
        // The rebuilt strip still points up while the panel is open.
        assertEquals(-90f, assertNotNull(rotatedStrip.findViewById<View>(R.id.zhuyin_more_key)).rotation)
    }

    @Test fun aRotationToAWideStripKeepsTheUpArrowToCloseThePanel() {
        val candidates = "一二三四五六七八九十甲乙丙丁戊己庚辛壬癸子丑寅卯辰巳午未申酉"
            .map { it.toString() }
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = mapOf("ㄋㄧˇ" to candidates)),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧˇ")
        val list = suggestions
        openPanel(inputView, strip)
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)

        val rotatedView = rotateAndRestart()
        val rotatedStrip = stripOf(rotatedView)
        // A tablet-wide strip holds the whole 18-entry window; the arrow must
        // stay, because only it closes the panel.
        layoutStrip(rotatedStrip, 2400)
        rotatedStrip.setSuggestions(list, false, true)
        idle()
        layoutPanel(rotatedView, width = 1080)

        val arrow = assertNotNull(rotatedStrip.findViewById<View>(R.id.zhuyin_more_key))
        assertEquals(-90f, arrow.rotation)
        assertTrue(assertNotNull(panelOf(rotatedView)).isVisible)
        assertEquals(18, stripWords(rotatedStrip).size)
        assertEquals(candidates.drop(18), panelWords(rotatedView))
    }

    @Test fun leavingTheFieldClosesThePanel() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧˇ")
        openPanel(inputView, strip)

        latinIME.mHandler.onFinishInputView(false)
        idle()

        assertFalse(assertNotNull(panelOf(inputView)).isVisible)
        assertTrue(inputView.findViewById<View>(R.id.keyboard_view).isVisible)
        assertEquals("你", text)
    }

    @Test fun switchingLanguageClosesThePanel() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧˇ")
        openPanel(inputView, strip)

        latinIME.switchToSubtype(englishSubtype)
        idle()

        assertFalse(assertNotNull(panelOf(inputView)).isVisible)
        assertFalse(latinIME.mInputLogic.isZhuyinActive())
    }

    @Test fun talkBackReadsEachCellsWord() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧˇ")
        openPanel(inputView, strip)

        for (cell in panelCells(inputView)) {
            assertEquals(cell.text.toString(), cell.contentDescription.toString())
        }
    }

    @Test fun panelCellsAreLaidOutLeftToRightAsWideAsTheirWords() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧˇ")
        openPanel(inputView, strip)

        val cells = panelCells(inputView)
        assertTrue(cells.size >= 3)
        for (cell in cells) {
            assertTrue(cell.width > 0, "${cell.text} has no width")
            assertTrue(cell.height > 0, "${cell.text} has no height")
        }
        assertEquals(cells.sortedBy { it.left }, cells)
        cells.zipWithNext().forEach { (left, right) ->
            assertTrue(right.left >= left.right, "${right.text} overlaps ${left.text}")
        }
        // The row is as tall as a key row, not the text's own height.
        assertTrue(cells[0].height > cells[0].textSize)
        assertEquals(cells[0].height, cells[1].height)
    }

    @Test fun theArrowShowsWhenTheStripHoldsItsWholeWindowButCandidatesRemain() {
        val manyCandidates = "一二三四五六七八九十甲乙丙丁戊己庚辛壬癸子丑寅卯辰".map { it.toString() }
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = mapOf("ㄋㄧˇ" to manyCandidates)),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = stripOf(inputView)
        // Wide enough for all 18 entries the strip is given.
        layoutStrip(strip, width = 4000)
        startZhuyin()

        type("ㄋㄧˇ")
        assertEquals(18, stripWords(strip).size)
        val arrow = assertNotNull(strip.findViewById<View>(R.id.zhuyin_more_key))
        assertTrue(arrow.isVisible)

        arrow.performClick()
        idle()
        layoutPanel(inputView)

        assertTrue(assertNotNull(panelOf(inputView)).isVisible)
        assertEquals(manyCandidates.drop(18), panelWords(inputView))
    }

    @Test fun thePanelHasAsManyRowsAsTheKeyboard() {
        val manyCandidates = "一二三四五六七八九十甲乙丙丁戊己庚辛壬癸".map { it.toString() }
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = mapOf("ㄋㄧˇ" to manyCandidates)),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄋㄧˇ")
        openPanel(inputView, strip)

        val keyboard = assertNotNull(
            inputView.findViewById<MainKeyboardView>(R.id.keyboard_view).keyboard
        )
        val keyRows = keyboard.sortedKeys.map { it.y }.distinct().size
        val rowHeight = keyboard.mMostCommonKeyHeight
        assertTrue(keyRows > 1 && rowHeight > 0)
        // Give the panel less than the keyboard's full height. It must still
        // draw one row per key row, not squeeze in only the rows that fit.
        layoutPanel(
            inputView,
            width = 220,
            height = keyboard.mTopPadding + rowHeight * (keyRows - 1) + rowHeight / 2
        )

        val cells = panelCells(inputView)
        assertEquals(keyRows, cells.map { it.top }.distinct().size)
        assertTrue(cells.isNotEmpty())
        assertTrue(cells.all { it.height == rowHeight }, "cells are key-row tall")
    }

    @Test fun aPasswordFieldReadsOnlyCandidate() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        type("ㄋㄧˇ")
        openPanel(inputView, strip)

        val cells = panelCells(inputView)
        assertTrue(cells.isNotEmpty())
        val neutral = latinIME.getString(R.string.zhuyin_candidate)
        for (cell in cells) {
            assertEquals(neutral, cell.contentDescription.toString())
        }
    }

    @Test fun englishNeverGetsThePanel() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        ShadowInputMethodService.reset()
        startInput()
        latinIME.switchToSubtype(englishSubtype)
        idle()

        type("hello")

        assertFalse(assertNotNull(panelOf(inputView)).isVisible)
        assertNull(strip.findViewById<View>(R.id.zhuyin_more_key))
        assertFalse(latinIME.mInputLogic.isZhuyinActive())
    }
}
