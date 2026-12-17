// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.english.EnglishModelEngine
import helium314.keyboard.latin.english.EnglishModelHolder
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.model.Tap
import helium314.keyboard.model.WordScore
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowLocaleManagerCompat::class,
    ShadowInputMethodManager2::class,
    ShadowInputMethodService::class,
])
class EnglishModelInputTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val inputLogic get() = latinIME.mInputLogic
    private lateinit var facilitator: DictionaryFacilitatorImpl
    private lateinit var holder: EnglishModelHolder

    private class FakeEngine : EnglishModelEngine {
        var sleeps = false
        val tokenizeCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val nextWordsCalls = java.util.concurrent.atomic.AtomicInteger(0)

        override fun tokenize(text: String): IntArray {
            tokenizeCalls.incrementAndGet()
            return intArrayOf(1, 2, 3)
        }

        override fun tap(x: Float, y: Float): Tap = Tap(intArrayOf(1), floatArrayOf(1f))

        override fun nextWords(contextIds: IntArray, taps: List<Tap>): List<WordScore> {
            nextWordsCalls.incrementAndGet()
            if (sleeps) Thread.sleep(2000)
            return listOf(WordScore("end", -0.1), WordScore("next", -1.0))
        }

        override fun close() {}
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun setText(text: String) {
        ShadowInputMethodService.text = text
        val end = text.length
        ShadowInputMethodService.selectionStart = end
        ShadowInputMethodService.selectionEnd = end
        ShadowInputMethodService.composingStart = -1
        ShadowInputMethodService.composingEnd = -1
        val editorInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = 0
        }
        latinIME.mHandler.onStartInput(editorInfo, false)
        latinIME.mHandler.onStartInputView(editorInfo, false)
        idle()
    }

    @Before fun setUp() {
        ShadowInputMethodService.reset()
        latinIME.prefs().edit { clear() }
        val inputView = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        latinIME.setInputView(inputView)
        setText("")
        latinIME.prefs().edit { putBoolean(Settings.PREF_USE_ENGLISH_MODEL, true) }
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        Settings.getInstance().loadSettings(
            latinIME,
            Locale.ENGLISH,
            InputAttributes(editorInfo, false, latinIME.packageName),
        )
    }

    @After fun tearDown() {
        if (::facilitator.isInitialized) facilitator.closeDictionaries()
        ShadowInputMethodService.reset()
        latinIME.prefs().edit { clear() }
        Settings.getInstance().loadSettings(
            latinIME,
            Locale.ENGLISH,
            InputAttributes(EditorInfo(), false, latinIME.packageName),
        )
    }

    @Test fun stripUpdateReturnsWithoutWaitingAndShowsWordsWhenReady() {
        val engine = FakeEngine()
        val opened = CountDownLatch(1)
        holder = EnglishModelHolder()
        facilitator = DictionaryFacilitatorImpl(
            openEnglishModel = {
                opened.countDown()
                engine
            },
            englishModelHolder = holder,
        )
        setText("I am going to the ")
        inputLogic.setFacilitator(facilitator)
        facilitator.resetDictionaries(
            latinIME, Locale.ENGLISH, false, false, false, false, "", null
        )
        assertTrue(opened.await(5, TimeUnit.SECONDS))
        val readyDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (holder.withEngine { true } != true) {
            assertTrue(System.nanoTime() < readyDeadline, "the fake model never became ready")
            Thread.sleep(2)
        }
        engine.sleeps = true

        val start = System.nanoTime()
        inputLogic.performUpdateSuggestionStripSync(Settings.getValues(), InputStyle.TYPING)
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        assertTrue(elapsedMillis < 300, "the strip update waited $elapsedMillis ms on the model")
        assertFalse(
            inputLogic.mSuggestedWords.any { it.word == "end" || it.word == "next" },
            "model words arrived before the fake model finished: ${inputLogic.mSuggestedWords}",
        )

        val modelDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (
            System.nanoTime() < modelDeadline &&
            inputLogic.mSuggestedWords.none { it.word == "end" }
        ) {
            ShadowLooper.idleMainLooper(150, TimeUnit.MILLISECONDS)
            idle()
            Thread.sleep(10)
        }
        assertEquals(
            listOf("end", "next"),
            inputLogic.mSuggestedWords.map { it.word }.filter { it == "end" || it == "next" },
        )
        assertEquals(1, engine.nextWordsCalls.get())
    }
}
