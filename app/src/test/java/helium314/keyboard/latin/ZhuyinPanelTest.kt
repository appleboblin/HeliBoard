// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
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
import kotlin.test.assertNotEquals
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
        private val readings: Map<String, List<String>>,
        private val next: Map<String, List<String>> = emptyMap()
    ) : ZhuyinLexicon {
        override fun candidates(reading: String): List<String>? = readings[reading]

        override fun prefixCandidates(prefix: String, limit: Int): List<String> = emptyList()

        override fun isLegalBaseSyllable(syllable: String): Boolean = false

        override fun nextWords(previous: String): List<String> = next[previous].orEmpty()
    }

    private val sixCandidates = listOf("你", "妳", "擬", "旎", "薿", "伱")
    private val manyCandidates = "一二三四五六七八九十甲乙丙丁戊己庚辛壬癸子丑寅卯辰巳午未申酉戌亥天地玄黃宇宙洪荒日月盈昃列張寒來暑往秋收冬藏"
        .map { it.toString() }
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

    private fun startZhuyin(
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        imeOptions: Int = 0
    ) {
        ShadowInputMethodService.reset()
        startInput(inputType, imeOptions)
        latinIME.switchToSubtype(zhuyinSubtype)
        idle()
    }

    private fun startInput(inputType: Int = InputType.TYPE_CLASS_TEXT, imeOptions: Int = 0) {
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

    /** The theme's key background drawable, as the keyboard view selects it. */
    private fun keyBackground(context: Context): Drawable {
        val attrs = context.obtainStyledAttributes(
            null,
            R.styleable.KeyboardView,
            R.attr.keyboardViewStyle,
            R.style.KeyboardView
        )
        return try {
            Settings.getValues().mColors.selectAndColorDrawable(attrs, ColorType.KEY_BACKGROUND)
        } finally {
            attrs.recycle()
        }
    }

    private fun draw(drawable: Drawable, width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, width, height)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }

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

    private fun pickFromStrip(word: String) {
        val index = (0 until suggestions.size).first { suggestions.getWord(it) == word }
        latinIME.pickSuggestionManually(suggestions.getInfo(index))
        idle()
    }

    private fun panelButton(inputView: View, description: String): View? {
        val panel = panelOf(inputView) as? ViewGroup ?: return null
        fun find(view: View): View? {
            if (view.contentDescription?.toString() == description) return view
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) {
                    find(view.getChildAt(index))?.let { return it }
                }
            }
            return null
        }
        return find(panel)
    }

    private fun panelDescriptions(inputView: View): List<String> {
        val panel = panelOf(inputView) as? ViewGroup ?: return emptyList()
        val descriptions = mutableListOf<String>()
        fun collect(view: View) {
            view.contentDescription?.toString()?.let { descriptions.add(it) }
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) collect(view.getChildAt(index))
            }
        }
        collect(panel)
        return descriptions
    }

    /** Gives the engine the same long list for each reading these tests type. */
    private fun installManyCandidates() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf(
                    "ㄋ" to manyCandidates,
                    "ㄋㄧ" to manyCandidates,
                    "ㄋㄧˇ" to manyCandidates
                )
            ),
            InMemoryUserDictionaryStore()
        )
    }

    private fun typeHardware(codePoint: Int) {
        latinIME.onEvent(
            Event.createHardwareKeypressEvent(codePoint, 0, 0, null, false)
        )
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

    @Test fun aFullPickWithNoNextWordsClosesThePanel() {
        // Incognito turns next words off, so nothing is left to show after the pick.
        latinIME.prefs().edit { putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, true) }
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

    @Test fun theArrowOpensTheNextWordPanelAfterTheStripEnds() {
        val nextWords = listOf("好", "是", "的", "嗎", "呢", "吧", "啊", "喔")
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄋㄧˇ" to listOf("你")),
                next = mapOf("你" to nextWords)
            ),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄋㄧˇ")
        pickFromStrip("你")
        val shown = stripWords(strip)
        assertTrue(shown.isNotEmpty())
        assertTrue(shown.size < nextWords.size, "some next words must not fit the strip")

        openPanel(inputView, strip)

        val panel = assertNotNull(panelOf(inputView))
        assertTrue(panel.isVisible)
        assertEquals(nextWords.drop(shown.size), panelWords(inputView))
        // The panel continues the strip instead of repeating it.
        assertEquals(nextWords.size, (shown + panelWords(inputView)).toSet().size)
    }

    @Test fun tappingNextWordsInThePanelChainsASentence() {
        val firstWords = listOf("天", "地", "玄", "黃", "宇", "宙", "洪", "荒")
        val secondWords = listOf("日", "月", "盈", "昃", "辰", "宿", "列", "張")
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄧ" to listOf("一")),
                next = mapOf("一" to firstWords) +
                    firstWords.associateWith { secondWords } +
                    secondWords.associateWith { listOf("人") }
            ),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄧ")
        pickFromStrip("一")
        openPanel(inputView, strip)

        val second = panelWords(inputView).first()
        clickPanelWord(inputView, second)
        assertEquals("一$second", text)
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)

        val third = panelWords(inputView).first()
        clickPanelWord(inputView, third)

        // Three words were written without the keys, each one picked from the
        // panel's next words.
        assertEquals("一$second$third", text)
        assertEquals("", composingText)
    }

    @Test fun aFullPickSwitchesTheOpenPanelToTheNextWords() {
        val nextWords = listOf("天", "地", "玄", "黃", "宇", "宙", "洪", "荒")
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄋㄧˇ" to sixCandidates),
                next = mapOf("薿" to nextWords)
            ),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄋㄧˇ")
        openPanel(inputView, strip)
        clickPanelWord(inputView, "薿")

        // The pick committed everything, so the panel stays open on what can
        // follow that word instead of closing and bringing the keys back.
        assertEquals("薿", text)
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)
        assertEquals(nextWords.drop(stripWords(strip).size), panelWords(inputView))
        assertFalse(inputView.findViewById<View>(R.id.keyboard_view).isVisible)
    }

    @Test fun backspaceInTheNextWordPanelDeletesOneCharacterFromTheField() {
        val nextWords = listOf("天", "地", "玄", "黃", "宇", "宙", "洪", "荒")
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄨㄛˇㄇㄣˊ" to listOf("我們")),
                next = mapOf("我們" to nextWords)
            ),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇㄇㄣˊ")
        pickFromStrip("我們")
        openPanel(inputView, strip)
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)

        val backspace = assertNotNull(
            panelButton(inputView, latinIME.getString(R.string.spoken_description_delete))
        )
        backspace.performClick()
        idle()

        assertEquals("我", text)
        assertEquals("", composingText)
        assertFalse(assertNotNull(panelOf(inputView)).isVisible)
        assertTrue(inputView.findViewById<View>(R.id.keyboard_view).isVisible)
    }

    @Test fun enterInTheNextWordPanelDoesTheFieldsActionAndClosesIt() {
        val nextWords = listOf("好", "是", "的", "嗎", "呢", "吧", "啊", "喔")
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄋㄧˇ" to listOf("你")),
                next = mapOf("你" to nextWords)
            ),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin(imeOptions = EditorInfo.IME_ACTION_SEARCH)

        type("ㄋㄧˇ")
        pickFromStrip("你")
        openPanel(inputView, strip)

        val enter = assertNotNull(
            panelButton(inputView, latinIME.getString(R.string.label_search_key)),
            panelDescriptions(inputView).toString()
        )
        enter.performClick()
        idle()

        assertEquals(EditorInfo.IME_ACTION_SEARCH, ShadowInputMethodService.lastEditorAction)
        assertFalse(assertNotNull(panelOf(inputView)).isVisible)
        assertTrue(inputView.findViewById<View>(R.id.keyboard_view).isVisible)
    }

    @Test fun aRotationKeepsTheNextWordPanelOpenWhenTheWideStripHoldsEveryWord() {
        val nextWords = listOf("天", "地", "玄", "黃", "宇", "宙", "洪", "荒")
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf("ㄨㄛˇ" to listOf("我")),
                next = mapOf("我" to nextWords)
            ),
            InMemoryUserDictionaryStore()
        )
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()

        type("ㄨㄛˇ")
        pickFromStrip("我")
        openPanel(inputView, strip)
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)
        val list = suggestions
        val next = list.map { it.word }

        val rotatedView = rotateAndRestart()
        val rotatedStrip = stripOf(rotatedView)
        // A landscape strip is wide enough for every next word. The panel must
        // stay open on its column rather than close on the rotation, with no
        // grid left to continue.
        layoutStrip(rotatedStrip, width = 2400)
        rotatedStrip.setSuggestions(list, false, true)
        idle()
        layoutPanel(rotatedView, width = 1080)

        assertEquals(next, stripWords(rotatedStrip))
        assertTrue(assertNotNull(panelOf(rotatedView)).isVisible)
        assertEquals(emptyList(), panelWords(rotatedView))
        assertEquals(-90f, assertNotNull(rotatedStrip.findViewById<View>(R.id.zhuyin_more_key)).rotation)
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
        // Everything is committed, so the panel has turned to next words; the
        // engine's punctuation fallback stands in with nothing else to offer.
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)
        assertTrue(panelWords(inputView).isNotEmpty())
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

    @Test fun hidingTheKeyboardWhileThePanelIsOpenBringsTheKeysBackWithThePanelClosed() {
        // Showing the keyboard again reads the selected subtype from
        // preferences, as Android's restart does; a user who types Zhuyin has
        // it selected.
        SubtypeSettings.addEnabledSubtype(latinIME.prefs(), zhuyinSubtype)
        SubtypeSettings.setSelectedSubtype(latinIME.prefs(), zhuyinSubtype)
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧˇ")
        openPanel(inputView, strip)
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)
        assertFalse(inputView.findViewById<View>(R.id.keyboard_view).isVisible)

        // Back hides the keyboard without finishing the field: Android tells
        // the input method the view is going away, then the window hides.
        latinIME.mHandler.onFinishInputView(false)
        latinIME.onWindowHidden()
        idle()

        assertFalse(
            assertNotNull(panelOf(inputView)).isVisible,
            "the panel closes when the keyboard hides"
        )
        assertTrue(
            inputView.findViewById<View>(R.id.keyboard_view).isVisible,
            "the keys are back when the keyboard hides"
        )

        // Tapping the field shows the keyboard again in the same editor, so
        // Android restarts the input view without finishing the input.
        val editorInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            initialSelStart = ShadowInputMethodService.selectionStart
            initialSelEnd = ShadowInputMethodService.selectionEnd
        }
        latinIME.mHandler.onStartInputView(editorInfo, false)
        latinIME.onWindowShown()
        idle()

        assertFalse(
            assertNotNull(panelOf(inputView)).isVisible,
            "the panel is still closed after the keyboard shows again"
        )
        assertTrue(
            inputView.findViewById<View>(R.id.keyboard_view).isVisible,
            "the keys are on screen after the keyboard shows again"
        )

        // The keyboard came back on its keys, so the next reading composes and
        // shows its candidates there instead of reopening the panel.
        type("ㄋㄧˇ")
        assertEquals("你", text)
        assertEquals(sixCandidates, suggestions.map { it.word })
        assertFalse(assertNotNull(panelOf(inputView)).isVisible)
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

    @Test fun aPressedCellShowsTheThemesKeyPressedBackground() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧˇ")
        openPanel(inputView, strip)

        val cell = panelCells(inputView).first()
        val width = cell.width
        val height = cell.height
        assertTrue(width > 0 && height > 0)

        val expected = keyBackground(cell.context)
        expected.state = intArrayOf(android.R.attr.state_pressed)
        val expectedBitmap = draw(expected, width, height)

        cell.isPressed = true
        val pressedBitmap = draw(assertNotNull(cell.background), width, height)
        cell.isPressed = false

        assertTrue(
            expectedBitmap.sameAs(pressedBitmap),
            "a pressed cell must draw the theme's key-pressed background"
        )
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

    @Test fun theArrowsPageThroughEveryCandidateAndGreyOutAtTheEnds() {
        installManyCandidates()
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧˇ")
        openPanel(inputView, strip)
        layoutPanel(inputView, width = 200)

        val shown = stripWords(strip)
        val expected = manyCandidates.drop(shown.size)
        val firstPage = panelWords(inputView)
        assertTrue(firstPage.isNotEmpty())
        assertTrue(firstPage.size < expected.size, "the first page must not hold the whole list")
        assertFalse(assertNotNull(panelButton(inputView, "Previous page")).isEnabled)
        assertTrue(assertNotNull(panelButton(inputView, "Next page")).isEnabled)

        val seen = firstPage.toMutableList()
        var pages = 1
        while (true) {
            val next = assertNotNull(panelButton(inputView, "Next page"))
            if (!next.isEnabled) break
            next.performClick()
            idle()
            layoutPanel(inputView, width = 200)
            val page = panelWords(inputView)
            assertTrue(page.isNotEmpty(), "page ${pages + 1} is empty")
            seen += page
            pages++
            assertTrue(pages < 20)
        }

        // The pages continue the strip in order, with every candidate once.
        assertEquals(expected, seen)
        assertEquals(expected.toSet().size, seen.size)
        assertTrue(assertNotNull(panelButton(inputView, "Previous page")).isEnabled)
    }

    @Test fun backspaceReturnsThePanelToTheFirstPage() {
        installManyCandidates()
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧˇ")
        openPanel(inputView, strip)
        layoutPanel(inputView, width = 200)
        val firstPage = panelWords(inputView)

        val next = assertNotNull(panelButton(inputView, "Next page"))
        assertTrue(next.isEnabled)
        next.performClick()
        idle()
        layoutPanel(inputView, width = 200)
        val secondPage = panelWords(inputView)
        assertTrue(secondPage.isNotEmpty())
        assertNotEquals(firstPage, secondPage)

        val backspace = assertNotNull(
            panelButton(inputView, latinIME.getString(R.string.spoken_description_delete))
        )
        backspace.performClick()
        idle()
        layoutPanel(inputView, width = 200)

        assertTrue(assertNotNull(panelOf(inputView)).isVisible)
        assertEquals(firstPage, panelWords(inputView))
    }

    @Test fun holdingBackspaceRepeatsUntilTheReadingIsGoneAndThePanelCloses() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧˇ")
        openPanel(inputView, strip)
        val panel = assertNotNull(panelOf(inputView)) as ZhuyinPanelView
        val backspace = assertNotNull(
            panelButton(inputView, latinIME.getString(R.string.spoken_description_delete))
        )
        val downTime = SystemClock.uptimeMillis()
        backspace.dispatchTouchEvent(
            MotionEvent.obtain(
                downTime, downTime, MotionEvent.ACTION_DOWN,
                backspace.width / 2f, backspace.height / 2f, 0
            )
        )
        idle()
        // The touch deleted one symbol. Drive the timer's own tick: each tick
        // rebuilds the panel, and the repeat must survive that until the
        // reading is gone and the panel closes.
        val readingAfterOnePress = 2
        val tick = panel.javaClass.getDeclaredField("repeatTick").apply { isAccessible = true }
            .get(panel) as Runnable
        repeat(readingAfterOnePress) {
            tick.run()
            idle()
        }

        assertEquals("", text)
        assertFalse(panel.isVisible)
        assertTrue(inputView.findViewById<View>(R.id.keyboard_view).isVisible)
    }

    @Test fun enterInThePanelCommitsTheSelectedCandidateAndShowsNextWords() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin(imeOptions = EditorInfo.IME_ACTION_SEARCH)
        type("ㄋㄧˇ")
        openPanel(inputView, strip)

        val enter = assertNotNull(
            panelButton(inputView, latinIME.getString(R.string.label_search_key)),
            panelDescriptions(inputView).toString()
        )
        enter.performClick()
        idle()

        assertEquals("你", text)
        assertEquals("", composingText)
        // The first Enter converts; the panel turns to the committed word's
        // next words instead of closing. They all fit in the strip, so the
        // panel keeps its column with no grid left to continue.
        assertEquals(listOf("好", "是", "的"), stripWords(strip))
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)
        assertEquals(emptyList(), panelWords(inputView))
        assertTrue(panelDescriptions(inputView).contains("Single characters"))
    }

    @Test fun aHardwareZhuyinKeyKeepsThePanelOpenOnPageOneAndAnotherKeyClosesIt() {
        installManyCandidates()
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧ")
        openPanel(inputView, strip)
        layoutPanel(inputView, width = 200)
        val firstPage = panelWords(inputView)

        val next = assertNotNull(panelButton(inputView, "Next page"))
        assertTrue(next.isEnabled)
        next.performClick()
        idle()
        layoutPanel(inputView, width = 200)
        assertNotEquals(firstPage, panelWords(inputView))

        typeHardware('ˇ'.code)
        layoutPanel(inputView, width = 200)
        assertTrue(assertNotNull(panelOf(inputView)).isVisible)
        assertEquals(firstPage, panelWords(inputView))

        typeHardware('a'.code)
        assertFalse(assertNotNull(panelOf(inputView)).isVisible)
        assertTrue(inputView.findViewById<View>(R.id.keyboard_view).isVisible)
        assertEquals("一a", text)
    }

    @Test fun aRotationResetsThePanelToTheFirstPage() {
        installManyCandidates()
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧˇ")
        openPanel(inputView, strip)
        layoutPanel(inputView, width = 200)
        val firstPage = panelWords(inputView)
        val list = suggestions

        val next = assertNotNull(panelButton(inputView, "Next page"))
        assertTrue(next.isEnabled)
        next.performClick()
        idle()
        layoutPanel(inputView, width = 200)
        assertNotEquals(firstPage, panelWords(inputView))

        val rotatedView = rotateAndRestart()
        val rotatedStrip = stripOf(rotatedView)
        layoutStrip(rotatedStrip)
        rotatedStrip.setSuggestions(list, false, true)
        idle()
        layoutPanel(rotatedView, width = 200)

        assertTrue(assertNotNull(panelOf(rotatedView)).isVisible)
        // Page one continues right after the rotated strip's row, which can hold
        // a different number of candidates in landscape.
        val rotated = panelWords(rotatedView)
        val expected = manyCandidates.drop(stripWords(rotatedStrip).size)
        assertTrue(rotated.isNotEmpty())
        assertTrue(rotated.size < expected.size, "there is a next page to come back from")
        assertEquals(expected.take(rotated.size), rotated)
    }

    @Test fun theRightColumnNamesItsKeysAndGivesEachOneKeyWidth() {
        val inputView = createInputView()
        val strip = stripOf(inputView)
        layoutStrip(strip)
        startZhuyin()
        type("ㄋㄧˇ")
        openPanel(inputView, strip)

        val keyboard = assertNotNull(
            inputView.findViewById<MainKeyboardView>(R.id.keyboard_view).keyboard
        )
        val previous = assertNotNull(panelButton(inputView, "Previous page"))
        val next = assertNotNull(panelButton(inputView, "Next page"))
        val backspace = assertNotNull(
            panelButton(inputView, latinIME.getString(R.string.spoken_description_delete))
        )
        val enter = assertNotNull(
            panelButton(inputView, latinIME.getString(R.string.spoken_description_return))
        )
        val buttons = listOf(previous, next, backspace, enter)
        for (button in buttons) {
            assertEquals(keyboard.mMostCommonKeyWidth, button.width, button.contentDescription.toString())
        }
        assertEquals(1, buttons.map { it.left }.distinct().size)
        assertEquals(buttons.sortedBy { it.top }, buttons)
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
