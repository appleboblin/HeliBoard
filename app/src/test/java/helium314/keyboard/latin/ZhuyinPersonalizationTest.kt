// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.zhuyin.ZhuyinEngine
import io.github.appleboblin.zhuyin.InMemoryUserDictionaryStore
import io.github.appleboblin.zhuyin.ZhuyinLexicon
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The Zhuyin side of HeliBoard's "Personalized suggestions" switch: turning it
 * off clears what Zhuyin learned, but not the words the user added by hand.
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
class ZhuyinPersonalizationTest {
    private class FakeLexicon : ZhuyinLexicon {
        override fun candidates(reading: String): List<String>? = null

        override fun prefixCandidates(prefix: String, limit: Int): List<String> = emptyList()

        override fun isLegalBaseSyllable(syllable: String): Boolean = false

        override fun nextWords(previous: String): List<String> = emptyList()
    }

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val store = InMemoryUserDictionaryStore()
    private lateinit var latinIME: LatinIME

    @Before fun installEngineAndSeedZhuyinData() {
        context.prefs().edit { putBoolean(Settings.PREF_KEY_USE_PERSONALIZED_DICTS, true) }
        store.addEntry("ㄋㄧˇ", "你")
        store.recordSelection("ㄋㄧˇ", "你")
        store.recordSelection("ㄋㄧˇ", "妳")
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(FakeLexicon(), store)
        latinIME = Robolectric.setupService(LatinIME::class.java)
    }

    @After fun reset() {
        ShadowInputMethodService.reset()
        latinIME.prefs().edit { clear() }
        ZhuyinEngine.resetForTesting()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Starting a new field reloads LatinIME's settings, as returning from Settings does. */
    private fun startInput() {
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        latinIME.mHandler.onStartInput(editorInfo, false)
        latinIME.mHandler.onStartInputView(editorInfo, false)
        idle()
    }

    @Test fun turningOffPersonalizedSuggestionsClearsZhuyinLearningButKeepsTheWordList() {
        // With the setting on, starting up keeps the seeded learning and word.
        assertEquals(2, store.learningEntryCount())
        assertEquals(listOf("你"), store.allEntries().map { it.word })

        latinIME.prefs().edit { putBoolean(Settings.PREF_KEY_USE_PERSONALIZED_DICTS, false) }
        startInput()

        assertEquals(0, store.learningEntryCount())
        assertEquals(emptyList(), store.getLearning())
        assertEquals(listOf("你"), store.allEntries().map { it.word })
        assertEquals(listOf("你"), store.getCandidates("ㄋㄧˇ"))
    }
}
