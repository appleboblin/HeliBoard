// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.common.LocaleUtils.constructLocale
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
import kotlin.test.assertTrue

/**
 * The first Zhuyin list of a cold start, laid out while the toolbar still hides
 * the candidate row (so the row has no width), must match a list laid out once
 * the row has its width.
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
class ZhuyinStripFirstLayoutTest {
    private companion object {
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

    private val candidates = listOf("你", "妳", "擬", "旎", "薿", "伱")
    private val zhuyinSubtype = SubtypeSettings
        .getResourceSubtypesForLocale("zh-TW".constructLocale())
        .first { it.mainLayoutNameOrQwerty() == "zhuyin" }

    private val store = InMemoryUserDictionaryStore()
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val suggestions get() = latinIME.mInputLogic.mSuggestedWords

    @Before fun installFakeEngine() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(readings = mapOf("ㄕ" to candidates)),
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

    private fun startZhuyin() {
        ShadowInputMethodService.reset()
        ShadowInputMethodService.currentInputType = InputType.TYPE_CLASS_TEXT
        ShadowInputMethodService.currentImeOptions = 0
        val editorInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = 0
        }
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

    private fun layoutStrip(strip: SuggestionStripView, width: Int = STRIP_WIDTH) {
        strip.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        strip.layout(0, 0, width, strip.measuredHeight)
        // The framework dispatches the global layout after a traversal; the row
        // uses it to lay the first Zhuyin list out again once it has a width.
        strip.findViewById<ViewGroup>(R.id.suggestions_strip)
            .viewTreeObserver.dispatchOnGlobalLayout()
    }

    private fun stripWords(strip: SuggestionStripView): List<String> {
        val list = strip.findViewById<ViewGroup>(R.id.suggestions_strip)
        return (0 until list.childCount).map { list.getChildAt(it) }
            .filterIsInstance<TextView>()
            .filter { it.text.isNotEmpty() }
            .map { it.text.toString() }
    }

    private fun stripHasArrow(strip: SuggestionStripView): Boolean {
        val list = strip.findViewById<ViewGroup>(R.id.suggestions_strip)
        return (0 until list.childCount).any { list.getChildAt(it).id == R.id.zhuyin_more_key }
    }

    @Test fun theFirstStripOfAColdStartMatchesTheOneAfterTheWidthIsKnown() {
        val inputView = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        latinIME.setInputView(inputView)
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)

        // A cold start shows the toolbar, so the candidate row is hidden on its
        // first layout and has no width yet.
        strip.setToolbarVisibility(true)
        layoutStrip(strip)

        startZhuyin()
        // The first list is laid out while the row is still hidden; the IME
        // then hides the toolbar, which gives the row its width.
        type("ㄕ")
        layoutStrip(strip)
        idle()

        val firstRow = stripWords(strip)
        val firstArrow = stripHasArrow(strip)

        // Laying the same list out once the row has its width is the row that
        // a later key shows.
        strip.setSuggestions(suggestions, false, true)
        idle()
        val laterRow = stripWords(strip)
        val laterArrow = stripHasArrow(strip)

        assertTrue(laterArrow)
        assertTrue(laterRow.size in 1 until candidates.size)
        assertEquals(laterRow, firstRow)
        assertEquals(laterArrow, firstArrow)
    }
}
