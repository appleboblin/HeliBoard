// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.res.Configuration
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.isVisible
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.common.Constants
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
import kotlin.test.assertTrue

/**
 * A field restart and a cursor-moving swipe through LatinIME, the controller and
 * the field shadow. The field never holds the reading: it lives in the
 * composition box above the strip.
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
class ZhuyinLifecycleTest {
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

    private val zhuyinSubtype = SubtypeSettings
        .getResourceSubtypesForLocale("zh-TW".constructLocale())
        .first { it.mainLayoutNameOrQwerty() == "zhuyin" }

    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val text get() = ShadowInputMethodService.text
    private val composingText get() = ShadowInputMethodService.composingText
    private val cursor get() = ShadowInputMethodService.cursor
    private val suggestions get() = latinIME.mInputLogic.mSuggestedWords

    @Before fun installFakeEngine() {
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(
            FakeLexicon(
                readings = mapOf(
                    "ㄋ" to listOf("呢"),
                    "ㄋㄧ" to listOf("尼"),
                    "ㄋㄧˇ" to listOf("你", "妳", "擬")
                )
            ),
            InMemoryUserDictionaryStore()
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

    /** A real input view, so the controller can draw the composition box in it. */
    private fun createInputView(): View {
        val inputView = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        latinIME.setInputView(inputView)
        return inputView
    }

    private fun compositionBox(inputView: View): TextView? =
        inputView.findViewWithTag(COMPOSITION_BOX_TAG)

    private fun stripWords(inputView: View): List<String> {
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        val list = strip.findViewById<android.view.ViewGroup>(R.id.suggestions_strip)
        return (0 until list.childCount).map { list.getChildAt(it) }
            .filterIsInstance<TextView>()
            .filter { it.text.isNotEmpty() }
            .map { it.text.toString() }
    }

    private fun startZhuyin(fieldText: String = "") {
        ShadowInputMethodService.reset()
        ShadowInputMethodService.text = fieldText
        ShadowInputMethodService.selectionStart = fieldText.length
        ShadowInputMethodService.selectionEnd = fieldText.length
        startInput()
        latinIME.switchToSubtype(zhuyinSubtype)
        idle()
    }

    private fun startInput(
        restarting: Boolean = false,
        inputType: Int = InputType.TYPE_CLASS_TEXT
    ) {
        ShadowInputMethodService.currentInputType = inputType
        val editorInfo = EditorInfo().apply { this.inputType = inputType }
        latinIME.mHandler.onStartInput(editorInfo, restarting)
        latinIME.mHandler.onStartInputView(editorInfo, restarting)
        idle()
    }

    /** Rotates and restarts input, returning the input view rebuilt for the new orientation. */
    private fun rotateAndRestart(qualifiers: String = "+land"): View {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val configuration = Configuration(latinIME.resources.configuration)
        latinIME.onConfigurationChanged(configuration)
        // The rebuilt input view arrives before input restarts, so the controller redraws
        // the reading into it and the restart's own toolbar handling runs afterwards.
        val newInputView = createInputView()
        // The app recreates its activity, so Android starts input in what it reports
        // as a new field: restarting is false and no finish-input comes first.
        startInput(restarting = false)
        return newInputView
    }

    private fun type(reading: String) {
        reading.forEach { symbol ->
            latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(symbol.code))
            idle()
        }
    }

    private fun codePoint(codePoint: Int) {
        latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(codePoint))
        idle()
    }

    @Test fun aSpaceBarSwipeCommitsTheReadingAndKeepsZhuyinOn() {
        createInputView()
        startZhuyin("abc")
        type("ㄋㄧˇ")
        assertEquals("abc", text)

        latinIME.mKeyboardActionListener.onHorizontalSpaceSwipe(-1)
        idle()

        assertEquals("abc你", text)
        assertEquals(3, cursor)

        // Zhuyin is still on: the next ㄋ starts a new reading instead of
        // typing the raw symbol into the field.
        type("ㄋ")
        assertEquals("abc你", text)
        assertEquals(listOf("呢"), suggestions.map { it.word })
        assertEquals("", composingText)
    }

    @Test fun aDeleteKeySwipeCommitsTheReadingAndKeepsZhuyinOn() {
        createInputView()
        startZhuyin("abc")
        type("ㄋㄧˇ")
        assertEquals("abc", text)

        latinIME.mKeyboardActionListener.onMoveDeletePointer(-1)
        idle()

        assertEquals("abc你", text)

        // The delete swipe keeps Zhuyin on too, so ㄋ starts a reading.
        type("ㄋ")
        assertEquals("abc你", text)
        assertEquals(listOf("呢"), suggestions.map { it.word })
        assertEquals("", composingText)
    }

    @Test fun aRotationRestartKeepsTheReadingAndItsCandidates() {
        createInputView()
        // On the owner's phone, "Auto show toolbar" is on. It must not cover the
        // candidates the controller redraws after the rotation.
        latinIME.prefs().edit { putBoolean(Settings.PREF_AUTO_SHOW_TOOLBAR, true) }
        startZhuyin()
        type("ㄋㄧˇ")
        assertEquals(listOf("你", "妳", "擬"), suggestions.map { it.word })

        // The app recreates its activity, so Android starts input in what it reports
        // as a new field, with no finish-input first. The reading must survive.
        val newInputView = rotateAndRestart()

        // The controller must draw the reading and its candidates into the rebuilt view.
        val box = assertNotNull(compositionBox(newInputView))
        assertTrue(box.isVisible)
        assertEquals("ㄋㄧˇ", box.text.toString())
        assertEquals("", text)
        // The open reading always shows the arrow, which takes room from the row.
        val shown = stripWords(newInputView)
        assertEquals(listOf("你", "妳", "擬").take(shown.size), shown)
        assertTrue(shown.isNotEmpty())
        assertNotNull(newInputView.findViewById<View>(R.id.zhuyin_more_key))
        val strip = newInputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        assertFalse(strip.findViewById<View>(R.id.toolbar_container).isVisible)
        assertTrue(strip.findViewById<View>(R.id.suggestions_strip).isVisible)

        codePoint(Constants.CODE_ENTER)

        assertEquals("你", text)
        assertEquals("", composingText)
        assertEquals(1, cursor)
    }

    @Test fun aSecondRotationKeepsTheReadingAndTheNextKeyComposes() {
        createInputView()
        startZhuyin()
        type("ㄋ")
        assertEquals("", text)
        assertEquals(listOf("呢"), suggestions.map { it.word })

        // Landscape: the app recreates its activity and Android starts input in
        // what it reports as a new field.
        val landscapeView = rotateAndRestart()
        val landscapeBox = assertNotNull(compositionBox(landscapeView))
        assertTrue(landscapeBox.isVisible)
        assertEquals("ㄋ", landscapeBox.text.toString())
        assertEquals("", text)

        // Back to portrait: the same restart, a second time.
        val portraitView = rotateAndRestart("+port")
        val portraitBox = assertNotNull(compositionBox(portraitView))
        assertTrue(portraitBox.isVisible)
        assertEquals("ㄋ", portraitBox.text.toString())
        assertEquals("", text)

        // The reading is still open, so the next key composes into it instead
        // of typing a raw symbol into the field or starting a new reading.
        type("ㄧ")
        assertEquals("", text)
        assertEquals("ㄋㄧ", portraitBox.text.toString())
        assertEquals(listOf("尼"), suggestions.map { it.word })
    }

    @Test fun aRestartWithANewInputTypeCommitsTheReading() {
        createInputView()
        startZhuyin()
        type("ㄋㄧˇ")
        assertEquals("", text)

        // The device never sends finish-input before restarting input in the same
        // view. A changed input type makes LatinIME treat it as a different field,
        // so the open reading must be committed instead of dropped with the session.
        startInput(
            restarting = true,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        )

        assertEquals("你", text)
        assertEquals("", composingText)
        assertEquals(1, cursor)
    }

    @Test fun aRestartWithoutAConfigurationChangeCommitsTheReading() {
        createInputView()
        startZhuyin()
        type("ㄋㄧˇ")
        assertEquals("", text)

        startInput(restarting = true)

        assertEquals("你", text)
        assertEquals("", composingText)
        assertEquals(1, cursor)
        assertTrue(latinIME.mInputLogic.isZhuyinActive())

        // The restarted field is still Zhuyin: the next ㄋ is a new reading.
        type("ㄋ")
        assertEquals("你", text)
        assertEquals(listOf("呢"), suggestions.map { it.word })
        assertEquals("", composingText)
    }
}
