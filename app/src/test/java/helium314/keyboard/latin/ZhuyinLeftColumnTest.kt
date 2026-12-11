// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.text.InputType
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.ColorSetting
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.LocaleUtils.constructLocale
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.mainLayoutNameOrQwerty
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.zhuyin.ZhuyinEngine
import helium314.keyboard.latin.zhuyin.ZhuyinPanelView
import io.github.appleboblin.zhuyin.InMemoryUserDictionaryStore
import io.github.appleboblin.zhuyin.ZhuyinLexicon
import kotlin.math.abs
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
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The panel's left column, driven through LatinIME and the field shadow: the
 * alternatives for one syllable, 單字, the box's syllable taps, and next-word
 * punctuation. The column is found by the tag its container gets.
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
class ZhuyinLeftColumnTest {
    private companion object {
        const val PANEL_TAG = "zhuyin_panel"
        const val COLUMN_TAG = "zhuyin_panel_column"
        const val BOX_TAG = "zhuyin_composition_box"
        const val SINGLE_CHARACTERS = "Single characters"
        const val ALTERNATIVE_READING = "Alternative reading"
        const val STRIP_WIDTH = 100
        const val MATCHING_THEME = "hint-text-equals-text"
        const val PALE_THEME = "pale-accent-on-light"
        const val HIGH_CONTRAST_THEME = "pink-accent-on-black"
        const val MIN_CONTRAST = 4.5
        const val MAX_HUE_DISTANCE = 20f

        /** The default light theme's accent, a fill colour that is pale as text. */
        const val PALE_ACCENT = 0xFFB0C6FF.toInt()

        /** The owner's accent: clearly readable as text on a black background. */
        const val PINK_ACCENT = 0xFFEE4BFF.toInt()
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

    private val readings = mapOf(
        // The toneless keys keep the syllables whole when the engine splits
        // the reading, as the bundled dictionary does. Their words are phrases,
        // so they do not make extra single-character alternatives.
        "ㄨㄛ" to listOf("我們"),
        "ㄏㄣ" to listOf("很好"),
        "ㄨㄛˇ" to listOf("我", "窩", "我們"),
        "ㄨㄧˇ" to listOf("衣"),
        "ㄨㄟˇ" to listOf("尾", "委"),
        "ㄨㄛˋ" to listOf("臥", "握"),
        "ㄨ" to listOf("屋", "烏"),
        "ㄏㄣˇ" to listOf("很", "狠"),
        "ㄏㄟˇ" to listOf("黑"),
        "ㄏㄤˇ" to listOf("航"),
        "ㄏㄣˋ" to listOf("恨")
    )

    private val zhuyinSubtype = SubtypeSettings
        .getResourceSubtypesForLocale("zh-TW".constructLocale())
        .first { it.mainLayoutNameOrQwerty() == "zhuyin" }

    private val store = InMemoryUserDictionaryStore()
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val text get() = ShadowInputMethodService.text
    private val suggestions get() = latinIME.mInputLogic.mSuggestedWords

    @Before fun installFakeEngine() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = readings),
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
        ShadowInputMethodService.currentInputType = inputType
        val editorInfo = EditorInfo().apply { this.inputType = inputType }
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

    private fun panelOf(inputView: View): ZhuyinPanelView? =
        inputView.findViewWithTag(PANEL_TAG)

    private fun layoutPanel(inputView: View, width: Int = 1080, height: Int = 400) {
        val panel = assertNotNull(panelOf(inputView))
        panel.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        panel.layout(0, 0, width, height)
    }

    private fun openPanel(inputView: View, strip: SuggestionStripView) {
        val arrow = assertNotNull(strip.findViewById<View>(R.id.zhuyin_more_key))
        arrow.performClick()
        idle()
        layoutPanel(inputView)
    }

    private fun panelWords(inputView: View): List<String> {
        val panel = panelOf(inputView) as? ViewGroup ?: return emptyList()
        return (0 until panel.childCount).map { panel.getChildAt(it) }
            .filterIsInstance<TextView>()
            .map { it.text.toString() }
    }

    private fun columnOf(inputView: View): ViewGroup? = inputView.findViewWithTag(COLUMN_TAG)

    private fun columnCells(inputView: View): List<TextView> {
        val column = columnOf(inputView) ?: return emptyList()
        return (0 until column.childCount).map { column.getChildAt(it) }
            .filterIsInstance<TextView>()
    }

    private fun columnWords(inputView: View): List<String> =
        columnCells(inputView).map { it.text.toString() }

    private fun suggestionColour(): Int =
        Settings.getValues().mColors.get(ColorType.SUGGESTED_WORD)

    /** The theme's plain accent colour, which the chosen entry starts from. */
    private fun accentColour(): Int =
        Settings.getValues().mColors.get(ColorType.EMOJI_CATEGORY_SELECTED)

    private fun stripColour(): Int =
        Settings.getValues().mColors.get(ColorType.STRIP_BACKGROUND)

    private fun contrast(colour: Int): Double =
        ColorUtils.calculateContrast(colour, stripColour())

    /**
     * Writes a user colour theme, makes it the day and night theme, and loads
     * it, so the input view built afterwards picks up its colours.
     */
    private fun useUserTheme(name: String, colours: List<ColorSetting>) {
        KeyboardTheme.writeUserColors(latinIME.prefs(), name, colours)
        latinIME.prefs().edit {
            putString(Settings.PREF_THEME_COLORS, name)
            putString(Settings.PREF_THEME_COLORS_NIGHT, name)
        }
        val oldSettings = Settings.getValues()
        Settings.getInstance().loadSettings(
            latinIME, oldSettings.mLocale, oldSettings.mInputAttributes
        )
    }

    /**
     * The chosen entry starts from the accent, stays readable on the strip,
     * keeps the accent's hue, and differs from the other entries. It has no fill.
     */
    private fun assertActiveEntry(cell: TextView) {
        val colour = cell.currentTextColor
        assertTrue(contrast(colour) >= MIN_CONTRAST, "${cell.text}: ${hex(colour)}")
        assertNotEquals(suggestionColour(), colour, cell.text.toString())
        assertKeepsAccentHue(colour)
        assertNull(cell.background as? ColorDrawable, cell.text.toString())
    }

    /** The correction may move the accent, but only along the same hue. */
    private fun assertKeepsAccentHue(colour: Int) {
        val accentHue = FloatArray(3).also { Color.colorToHSV(accentColour(), it) }[0]
        val hue = FloatArray(3).also { Color.colorToHSV(colour, it) }[0]
        val difference = abs(accentHue - hue)
        val distance = minOf(difference, 360f - difference)
        assertTrue(distance <= MAX_HUE_DISTANCE, "${hex(colour)} is $distance° from the accent")
    }

    private fun hex(colour: Int) = "#%06X".format(colour and 0xFFFFFF)

    /** Every other entry keeps the plain suggestion colour, with no fill. */
    private fun assertInactiveEntry(cell: TextView) {
        assertEquals(suggestionColour(), cell.currentTextColor, cell.text.toString())
        assertNull(cell.background as? ColorDrawable, cell.text.toString())
    }

    /** With no active entry, every entry keeps the strip's plain suggestion colour. */
    private fun assertNoEntryActive(cells: List<TextView>) {
        assertTrue(cells.all { it.currentTextColor == suggestionColour() })
        assertTrue(cells.all { it.background !is ColorDrawable })
    }

    private fun clickColumn(inputView: View, label: String) {
        columnCells(inputView).first { it.text.toString() == label }.performClick()
        idle()
    }

    private fun pickFromStrip(word: String) {
        val index = (0 until suggestions.size).first { suggestions.getWord(it) == word }
        latinIME.pickSuggestionManually(suggestions.getInfo(index))
        idle()
    }

    private fun boxOf(inputView: View): TextView =
        assertNotNull(inputView.findViewWithTag(BOX_TAG))

    private fun layoutBox(box: TextView) {
        // The controller clamps the box to the real input view's width; that
        // view is not laid out here, so give the box room to draw its text.
        box.maxWidth = Int.MAX_VALUE
        box.measure(
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        box.layout(0, 0, box.measuredWidth, box.measuredHeight)
    }

    /** Taps the box at the centre of the character at [offset] in its text. */
    private fun tapBox(box: TextView, offset: Int): Boolean {
        layoutBox(box)
        val layout = assertNotNull(box.layout)
        val x = layout.getPrimaryHorizontal(offset) + 0.01f + box.totalPaddingLeft
        val y = (layout.getLineTop(0) + layout.getLineBottom(0)) / 2f +
            box.totalPaddingTop - box.scrollY
        val downTime = 0L
        val down = MotionEvent.obtain(
            downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0
        )
        val up = MotionEvent.obtain(
            downTime, downTime + 1, MotionEvent.ACTION_UP, x, y, 0
        )
        val handled = box.dispatchTouchEvent(down) and box.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
        return handled
    }

    private fun highlightedText(box: TextView): List<String> {
        val spanned = box.text as? Spanned ?: return emptyList()
        return spanned.getSpans(0, spanned.length, BackgroundColorSpan::class.java).map { span ->
            spanned.subSequence(spanned.getSpanStart(span), spanned.getSpanEnd(span)).toString()
        }
    }

    private fun occurrences(words: List<String>) = words.toSet()

    @Test fun theArrowOpensTheColumnWhenEveryCandidateFitsInTheStrip() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        // Wide enough for every candidate of the short reading.
        layoutStrip(strip, width = 2000)
        startZhuyin()

        type("ㄨㄛˇ")
        assertEquals(listOf("我", "窩", "我們"), stripWords(strip))
        val arrow = assertNotNull(strip.findViewById<View>(R.id.zhuyin_more_key))
        assertEquals(90f, arrow.rotation)

        openPanel(inputView, strip)

        assertTrue(assertNotNull(panelOf(inputView)).isVisible)
        assertEquals(
            listOf("ㄨㄛˇ", "ㄨㄧˇ", "ㄨㄟˇ", "ㄨ", "ㄨㄛˋ", "單字"),
            columnWords(inputView)
        )

        // The column fixes a mistyped syllable even though the strip holds
        // the whole candidate list.
        clickColumn(inputView, "ㄨㄧˇ")
        assertEquals(listOf("衣"), stripWords(strip))
        assertNotNull(strip.findViewById<View>(R.id.zhuyin_more_key))
    }

    @Test fun theGridStaysEmptyWhenEveryCandidateFitsInTheStrip() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        // Wide enough for every candidate of the short reading.
        layoutStrip(strip, width = 2000)
        startZhuyin()

        type("ㄨㄛˇ")
        assertEquals(listOf("我", "窩", "我們"), stripWords(strip))

        openPanel(inputView, strip)

        // The strip already shows every candidate, so the grid shows none of
        // them again. The left column still opens on the reading.
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)
        assertEquals(emptyList(), panelWords(inputView))
        assertEquals(
            listOf("ㄨㄛˇ", "ㄨㄧˇ", "ㄨㄟˇ", "ㄨ", "ㄨㄛˋ", "單字"),
            columnWords(inputView)
        )

        // A reading with one candidate also fits whole, so the grid stays empty.
        clickColumn(inputView, "ㄨㄧˇ")
        assertEquals(listOf("衣"), stripWords(strip))
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)
        assertEquals(emptyList(), panelWords(inputView))
    }

    @Test fun pickingALongerReadingInTheColumnContinuesTheGridAfterTheStrip() {
        val longer = listOf("尾", "委", "偉", "偽", "緯", "葦")
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = readings + ("ㄨㄟˇ" to longer)),
            store
        )
        val inputView = createInputView()
        val strip = stripOf(inputView)
        // Narrow enough that the short reading fits whole and the longer one
        // does not.
        layoutStrip(strip, width = 240)
        startZhuyin()

        type("ㄨㄛˇ")
        openPanel(inputView, strip)
        assertEquals(emptyList(), panelWords(inputView))

        clickColumn(inputView, "ㄨㄟˇ")

        // The new reading is longer than the strip, so the grid continues it.
        val shown = stripWords(strip)
        assertTrue(shown.isNotEmpty() && shown.size < longer.size, "$shown of $longer")
        assertEquals(longer.drop(shown.size), panelWords(inputView))
    }

    @Test fun theColumnListsTheFirstSyllableItsAlternativesAndSingleCharacters() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇㄏㄣˇ")
        openPanel(inputView, strip)

        assertEquals(
            listOf("ㄨㄛˇ", "ㄨㄧˇ", "ㄨㄟˇ", "ㄨ", "ㄨㄛˋ", "單字"),
            columnWords(inputView)
        )
        // The default syllable is the first one not converted, and the box
        // highlights it.
        assertTrue(highlightedText(boxOf(inputView)).contains("ㄨㄛˇ"))
    }

    @Test fun tappingASyllableInTheBoxSelectsItForTheColumn() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇㄏㄣˇ")
        openPanel(inputView, strip)
        val box = boxOf(inputView)
        val second = box.text.toString().indexOf("ㄏ")
        assertTrue(second > 0)

        assertTrue(tapBox(box, second), "the box takes the tap while the panel is open")
        idle()

        assertEquals(
            listOf("ㄏㄣˇ", "ㄏㄟˇ", "ㄏㄤˇ", "ㄏㄣˋ", "單字"),
            columnWords(inputView)
        )
        assertTrue(highlightedText(box).contains("ㄏㄣˇ"))
        assertFalse(highlightedText(box).contains("ㄨㄛˇ"))
    }

    @Test fun tapsInTheBoxPassThroughWhileThePanelIsClosed() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇㄏㄣˇ")
        val box = boxOf(inputView)
        val second = box.text.toString().indexOf("ㄏ")

        // With no panel the box must not take the tap: the input view's
        // touchable region does not cover it, so the app behind receives it.
        assertFalse(tapBox(box, second))
        assertTrue(suggestions.map { it.word }.isNotEmpty())
    }

    @Test fun choosingAnAlternativeUpdatesTheStripAndChoosingItAgainRestoresIt() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇㄏㄣˇ")
        openPanel(inputView, strip)
        val full = suggestions.map { it.word }
        clickColumn(inputView, "ㄨㄟˇ")

        assertEquals(listOf("尾", "委"), suggestions.map { it.word })
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)
        assertEquals(listOf("單字"), columnWords(inputView).filter { it == "單字" })

        clickColumn(inputView, "ㄨㄟˇ")
        assertEquals(full, suggestions.map { it.word })

        // The syllable as typed also goes back to the full list.
        clickColumn(inputView, "ㄨㄟˇ")
        clickColumn(inputView, "ㄨㄛˇ")
        assertEquals(full, suggestions.map { it.word })
    }

    @Test fun aPickUnderAnAlternativeConvertsOnlyThatSyllableAndIsNotLearned() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇㄏㄣˇ")
        openPanel(inputView, strip)
        clickColumn(inputView, "ㄨㄟˇ")
        pickFromStrip("尾")

        // A partial pick keeps the converted syllable in the box, so nothing
        // reaches the field until the second syllable is picked.
        assertEquals("", text)
        assertEquals("尾ㄏㄣˇ", boxOf(inputView).text.toString())
        assertEquals(readings.getValue("ㄏㄣˇ"), suggestions.map { it.word })

        pickFromStrip("很")
        assertEquals("尾很", text)
        assertTrue(store.getLearningCounts(listOf("ㄨㄛˇ", "ㄨㄟˇ")).isEmpty())
        assertEquals(1, store.getLearningCounts(listOf("ㄏㄣˇ"))["很"])
    }

    @Test fun singleCharactersNarrowsTheCandidatesAndTogglesBack() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇ")
        openPanel(inputView, strip)
        clickColumn(inputView, "單字")

        assertEquals(listOf("我", "窩"), suggestions.map { it.word })
        assertTrue(panelWords(inputView).all { it.codePointCount(0, it.length) == 1 })

        clickColumn(inputView, "單字")
        assertEquals(readings.getValue("ㄨㄛˇ"), suggestions.map { it.word })
    }

    @Test fun choosingAnAlternativeShowsItInTheAccentColour() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇ")
        openPanel(inputView, strip)
        // Nothing is chosen yet, so every entry keeps the plain suggestion colour.
        assertNoEntryActive(columnCells(inputView))

        clickColumn(inputView, "ㄨㄟˇ")

        val chosen = columnCells(inputView).single { it.text.toString() == "ㄨㄟˇ" }
        assertActiveEntry(chosen)
        for (cell in columnCells(inputView).filter { it !== chosen }) assertInactiveEntry(cell)

        // Choosing it again restores the full list, so no entry is active.
        clickColumn(inputView, "ㄨㄟˇ")
        assertNoEntryActive(columnCells(inputView))
    }

    @Test fun choosingSingleCharactersShowsItInTheAccentColour() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇ")
        openPanel(inputView, strip)
        clickColumn(inputView, "單字")

        val chosen = columnCells(inputView).single { it.text.toString() == "單字" }
        assertActiveEntry(chosen)
        for (cell in columnCells(inputView).filter { it !== chosen }) assertInactiveEntry(cell)
    }

    @Test fun choosingNextWordSingleCharactersShowsItInTheAccentColour() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄨㄛˇ" to listOf("我")),
                next = mapOf("我" to listOf("我們", "我", "你好", "你"))
            ),
            store
        )
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇ")
        pickFromStrip("我")
        openPanel(inputView, strip)
        clickColumn(inputView, "單字")

        val chosen = columnCells(inputView).single { it.text.toString() == "單字" }
        assertActiveEntry(chosen)
        for (cell in columnCells(inputView).filter { it !== chosen }) assertInactiveEntry(cell)
    }

    @Test fun aThemeWithTheSameHintAndTextColoursStillShowsTheChosenEntry() {
        // The owner's theme sets the text and the hint text to white on black,
        // so an entry drawn in the hint colour cannot be told from the others.
        useUserTheme(
            MATCHING_THEME,
            listOf(
                ColorSetting(KeyboardTheme.COLOR_BACKGROUND, auto = false, color = Color.BLACK),
                ColorSetting(KeyboardTheme.COLOR_TEXT, auto = false, color = Color.WHITE),
                ColorSetting(KeyboardTheme.COLOR_HINT_TEXT, auto = false, color = Color.WHITE),
                ColorSetting(KeyboardTheme.COLOR_ACCENT, auto = false, color = PINK_ACCENT)
            )
        )
        val colors = Settings.getValues().mColors
        assertEquals(colors.get(ColorType.KEY_TEXT), colors.get(ColorType.KEY_HINT_TEXT))

        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇ")
        openPanel(inputView, strip)
        clickColumn(inputView, "ㄨㄟˇ")

        val cells = columnCells(inputView)
        val chosen = cells.single { it.text.toString() == "ㄨㄟˇ" }
        val others = cells.filter { it !== chosen }
        assertActiveEntry(chosen)
        for (cell in others) assertInactiveEntry(cell)
        assertNotEquals(colors.get(ColorType.KEY_HINT_TEXT), chosen.currentTextColor)
        assertNotEquals(others.first().currentTextColor, chosen.currentTextColor)
    }

    @Test fun aPaleAccentOnALightBackgroundIsBlendedUntilTheChosenEntryReads() {
        // The default light theme's accent is a pale fill colour, nearly
        // invisible as text on the strip. A theme that keeps those colours
        // must still show the chosen entry clearly.
        useUserTheme(
            PALE_THEME,
            listOf(
                ColorSetting(KeyboardTheme.COLOR_BACKGROUND, auto = false, color = 0xFFE8EAED.toInt()),
                ColorSetting(KeyboardTheme.COLOR_KEYS, auto = false, color = Color.WHITE),
                ColorSetting(KeyboardTheme.COLOR_TEXT, auto = false, color = 0xFF37474F.toInt()),
                ColorSetting(KeyboardTheme.COLOR_ACCENT, auto = false, color = PALE_ACCENT)
            )
        )
        assertEquals(PALE_ACCENT, accentColour())
        assertTrue(contrast(PALE_ACCENT) < MIN_CONTRAST, "the pale accent is the case to fix")

        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇ")
        openPanel(inputView, strip)
        clickColumn(inputView, "ㄨㄟˇ")

        val cells = columnCells(inputView)
        val chosen = cells.single { it.text.toString() == "ㄨㄟˇ" }
        assertActiveEntry(chosen)
        assertNotEquals(PALE_ACCENT, chosen.currentTextColor)
        for (cell in cells.filter { it !== chosen }) assertInactiveEntry(cell)
    }

    @Test fun aHighContrastAccentIsUsedAsItIs() {
        // An accent that already reads on the strip keeps exactly its colour;
        // the contrast correction must not move it.
        useUserTheme(
            HIGH_CONTRAST_THEME,
            listOf(
                ColorSetting(KeyboardTheme.COLOR_BACKGROUND, auto = false, color = Color.BLACK),
                ColorSetting(KeyboardTheme.COLOR_TEXT, auto = false, color = Color.WHITE),
                ColorSetting(KeyboardTheme.COLOR_HINT_TEXT, auto = false, color = Color.WHITE),
                ColorSetting(KeyboardTheme.COLOR_ACCENT, auto = false, color = PINK_ACCENT)
            )
        )
        assertEquals(PINK_ACCENT, accentColour())
        assertTrue(contrast(PINK_ACCENT) >= MIN_CONTRAST, hex(PINK_ACCENT))

        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇ")
        openPanel(inputView, strip)
        clickColumn(inputView, "ㄨㄟˇ")

        val cells = columnCells(inputView)
        val chosen = cells.single { it.text.toString() == "ㄨㄟˇ" }
        assertEquals(PINK_ACCENT, chosen.currentTextColor)
        for (cell in cells.filter { it !== chosen }) assertInactiveEntry(cell)
    }

    @Test fun theNextWordColumnTypesPunctuationAndClearsTheNextWords() {
        val nextWords = listOf("我們", "我", "你好", "你", "好的", "是", "的", "嗎")
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄨㄛˇ" to listOf("我")),
                next = mapOf("我" to nextWords)
            ),
            store
        )
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇ")
        pickFromStrip("我")
        openPanel(inputView, strip)
        assertEquals(listOf("？", "！", "……", "～", "單字"), columnWords(inputView))

        clickColumn(inputView, "！")

        assertEquals("我！", text)
        assertEquals(0, suggestions.size)
        assertFalse(assertNotNull(panelOf(inputView)).isVisible)
        assertTrue(inputView.findViewById<View>(R.id.keyboard_view).isVisible)
    }

    @Test fun theArrowOpensTheNextWordColumnWhenEveryWordFitsInTheStrip() {
        val nextWords = listOf("的", "笑", "像", "了", "好", "幾", "不", "處")
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄏㄠˇ" to listOf("好")),
                next = mapOf("好" to nextWords)
            ),
            store
        )
        val inputView = createInputView()
        val strip = stripOf(inputView)
        // Wide enough for every next word and the arrow.
        layoutStrip(strip, width = 2000)
        startZhuyin()

        type("ㄏㄠˇ")
        pickFromStrip("好")
        assertEquals(nextWords, stripWords(strip))
        val arrow = assertNotNull(strip.findViewById<View>(R.id.zhuyin_more_key))
        assertEquals(90f, arrow.rotation)

        openPanel(inputView, strip)

        // Nothing is left after the strip, so the grid is empty. The column
        // still reaches punctuation and 單字.
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)
        assertEquals(emptyList(), panelWords(inputView))
        assertEquals(listOf("？", "！", "……", "～", "單字"), columnWords(inputView))

        clickColumn(inputView, "！")
        assertEquals("好！", text)
    }

    @Test fun singleCharactersNarrowsTheNextWordsAndTogglesBack() {
        // The engine puts its starter phrases for 我 before the lexicon's, so
        // these are the next words the panel and strip actually show.
        val nextWords = listOf("想", "是", "要", "的", "我們", "我", "你好", "你")
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄨㄛˇ" to listOf("我")),
                next = mapOf("我" to listOf("我們", "我", "你好", "你", "好的", "是", "的", "嗎"))
            ),
            store
        )
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇ")
        pickFromStrip("我")
        openPanel(inputView, strip)
        clickColumn(inputView, "單字")

        val narrowed = occurrences(stripWords(strip) + panelWords(inputView))
        assertTrue(narrowed.isNotEmpty())
        assertTrue(narrowed.all { it.codePointCount(0, it.length) == 1 }, narrowed.toString())
        assertTrue(narrowed.containsAll(listOf("我", "你", "是", "的")))
        assertFalse(narrowed.contains("我們"))
        assertFalse(narrowed.contains("你好"))

        clickColumn(inputView, "單字")
        val restored = occurrences(stripWords(strip) + panelWords(inputView))
        assertTrue(restored.containsAll(nextWords), restored.toString())
    }

    @Test fun talkBackReadsTheReadingsAndSingleCharacters() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇ")
        openPanel(inputView, strip)
        val entries = columnCells(inputView)
        assertEquals("ㄨㄛˇ", entries[0].contentDescription?.toString())
        assertEquals("單字", entries.last().text.toString())
        assertEquals(SINGLE_CHARACTERS, entries.last().contentDescription?.toString())
    }

    @Test fun aPasswordFieldDoesNotSpeakTheReadings() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)

        type("ㄨㄛˇ")
        openPanel(inputView, strip)
        val entries = columnCells(inputView)
        assertTrue(entries.size > 1)
        for (entry in entries.dropLast(1)) {
            assertEquals(ALTERNATIVE_READING, entry.contentDescription?.toString())
        }
        assertEquals(SINGLE_CHARACTERS, entries.last().contentDescription?.toString())
    }
}
