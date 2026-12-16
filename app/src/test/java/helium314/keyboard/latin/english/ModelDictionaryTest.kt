// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.english

import android.content.Context
import android.content.SharedPreferences
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.NgramContext
import helium314.keyboard.latin.common.ComposedData
import helium314.keyboard.latin.common.InputPointers
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValues
import helium314.keyboard.latin.settings.SettingsValuesForSuggestion
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.model.WordScore
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import java.io.FileNotFoundException
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ModelDictionaryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var prefs: SharedPreferences

    private class FakeEnvironment(
        var contextText: CharSequence? = "I am going to the ",
        var zhuyinActive: Boolean = false,
    ) : EnglishModelEnvironment {
        var maxCharsRequested: Int? = null

        override fun textBeforeCursor(maxChars: Int): CharSequence? {
            maxCharsRequested = maxChars
            return contextText
        }

        override fun isZhuyinActive(): Boolean = zhuyinActive
    }

    private class FakeEngine(
        var tokenIds: IntArray = intArrayOf(1, 2, 3),
        var words: List<WordScore> = listOf(
            WordScore("end", -0.1),
            WordScore("next", -1.0),
            WordScore("right", -2.1),
        ),
    ) : EnglishModelEngine {
        val tokenizeInputs = mutableListOf<String>()
        val nextWordInputs = mutableListOf<List<Int>>()
        var closed = false

        override fun tokenize(text: String): IntArray {
            tokenizeInputs += text
            return tokenIds
        }

        override fun nextWords(contextIds: IntArray): List<WordScore> {
            nextWordInputs += contextIds.toList()
            return words
        }

        override fun close() {
            closed = true
        }
    }

    @Before fun setUp() {
        ShadowLog.setupLogging()
        ShadowLog.clear()
        prefs = context.prefs()
        prefs.edit().clear().commit()
    }

    @After fun tearDown() {
        prefs.edit().clear().commit()
        ShadowLog.clear()
    }

    private fun settings(
        useModel: Boolean = true,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        imeOptions: Int = 0,
    ): SettingsValues {
        prefs.edit().putBoolean(Settings.PREF_USE_ENGLISH_MODEL, useModel).commit()
        val editorInfo = EditorInfo().apply {
            this.inputType = inputType
            this.imeOptions = imeOptions
        }
        return SettingsValues(
            context,
            prefs,
            context.resources,
            InputAttributes(editorInfo, false, context.packageName),
        )
    }

    private fun dictionary(
        locale: Locale = Locale.ENGLISH,
        settings: SettingsValues = settings(),
        environment: FakeEnvironment = FakeEnvironment(),
        engine: FakeEngine = FakeEngine(),
        openModel: () -> EnglishModelEngine = { engine },
    ) = ModelDictionary(
        locale = locale,
        environmentProvider = { environment },
        openModel = openModel,
        settingsProvider = { settings },
    )

    private fun suggestionsFor(
        dictionary: ModelDictionary,
        composedData: ComposedData = ComposedData(InputPointers(1), false, ""),
    ): ArrayList<SuggestedWordInfo>? = dictionary.getSuggestions(
        composedData,
        NgramContext.EMPTY_PREV_WORDS_INFO,
        0L,
        SettingsValuesForSuggestion(false, false),
        0,
        1f,
        floatArrayOf(-1f),
    )

    private fun dictionaryLogs() = ShadowLog.getLogsForTag(ModelDictionary.TAG)

    @Test fun settingOffReturnsNothingAndDoesNotOpenModel() {
        var opens = 0
        val dictionary = dictionary(
            settings = settings(useModel = false),
            openModel = { opens++; FakeEngine() },
        )

        assertNull(suggestionsFor(dictionary))
        assertEquals(0, opens)
    }

    @Test fun nonEnglishLocaleReturnsNothingAndDoesNotOpenModel() {
        var opens = 0
        val dictionary = dictionary(
            locale = Locale.FRENCH,
            openModel = { opens++; FakeEngine() },
        )

        assertNull(suggestionsFor(dictionary))
        assertEquals(0, opens)
    }

    @Test fun zhuyinActiveReturnsNothingAndDoesNotOpenModel() {
        var opens = 0
        val dictionary = dictionary(
            environment = FakeEnvironment(zhuyinActive = true),
            openModel = { opens++; FakeEngine() },
        )

        assertNull(suggestionsFor(dictionary))
        assertEquals(0, opens)
    }

    @Test fun passwordFieldReturnsNothingAndDoesNotOpenModel() {
        var opens = 0
        val dictionary = dictionary(
            settings = settings(
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            ),
            openModel = { opens++; FakeEngine() },
        )

        assertNull(suggestionsFor(dictionary))
        assertEquals(0, opens)
    }

    @Test fun noLearningFieldReturnsNothingAndDoesNotOpenModel() {
        var opens = 0
        val dictionary = dictionary(
            settings = settings(imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING),
            openModel = { opens++; FakeEngine() },
        )

        assertNull(suggestionsFor(dictionary))
        assertEquals(0, opens)
    }

    @Test fun lettersTypedAndBatchModeReturnNothingAndDoNotOpenModel() {
        var opens = 0
        val dictionary = dictionary(openModel = { opens++; FakeEngine() })

        assertNull(suggestionsFor(dictionary, ComposedData(InputPointers(1), false, "hel")))
        assertNull(suggestionsFor(dictionary, ComposedData(InputPointers(1), true, "")))
        assertEquals(0, opens)
    }

    @Test fun missingOrFailedModelFallsBackAndLogsOnceWithoutTypedText() {
        val secretText = "secret words typed in the field"
        val environment = FakeEnvironment(contextText = secretText)
        var opens = 0
        val dictionary = dictionary(
            environment = environment,
            openModel = {
                opens++
                throw FileNotFoundException("english_model/model-q6_k.gguf")
            },
        )

        assertNull(suggestionsFor(dictionary))
        assertNull(suggestionsFor(dictionary))
        assertEquals(1, opens)

        val logs = dictionaryLogs()
        assertEquals(1, logs.size, logs.joinToString("\n") { it.msg })
        val loggedText = logs.joinToString("\n") { "${it.msg}\n${it.throwable?.stackTraceToString().orEmpty()}" }
        assertFalse(loggedText.contains(secretText), loggedText)
    }

    @Test fun unsupportedAbiLinkageErrorFallsBack() {
        val dictionary = dictionary(
            openModel = { throw UnsatisfiedLinkError("liblatinime_model.so") },
        )

        assertNull(suggestionsFor(dictionary))
        assertEquals(1, dictionaryLogs().size)
    }

    @Test fun modelWordsArePredictionsJustBelowUserHistoryScores() {
        val engine = FakeEngine()
        val dictionary = dictionary(engine = engine)

        val suggestions = assertNotNull(suggestionsFor(dictionary))

        assertEquals(listOf("end", "next", "right"), suggestions.map { it.word })
        // User-history next-word predictions score 200+, while the main
        // dictionary's next words score below 190 (e.g. the main predictions
        // for "I am going to the" are 184, 175 and 168). Model words sit just
        // below the user-history ones until the merging ticket.
        assertEquals(listOf(199, 198, 197), suggestions.map { it.score })
        assertTrue(suggestions.all { it.score < 200 })
        assertTrue(suggestions.all { it.score > 184 })
        assertTrue(suggestions.all { it.kind == SuggestedWordInfo.KIND_PREDICTION })
        assertTrue(suggestions.all { it.sourceDict === dictionary })
    }

    @Test fun contextDropsTrailingSpaceAndKeepsLast32Tokens() {
        val engine = FakeEngine(tokenIds = IntArray(40) { it + 1 })
        val environment = FakeEnvironment(contextText = "I am going to the   ")
        val dictionary = dictionary(environment = environment, engine = engine)

        assertNotNull(suggestionsFor(dictionary))

        assertEquals(listOf("I am going to the"), engine.tokenizeInputs)
        assertEquals((9..40).toList(), engine.nextWordInputs.single())
        assertEquals(ModelDictionary.MAX_CONTEXT_CHARS, environment.maxCharsRequested)
    }

    @Test fun shortContextIsKeptWhole() {
        val engine = FakeEngine(tokenIds = intArrayOf(4, 5, 6))
        val dictionary = dictionary(
            environment = FakeEnvironment(contextText = "hi"),
            engine = engine,
        )

        assertNotNull(suggestionsFor(dictionary))

        assertEquals(listOf("hi"), engine.tokenizeInputs)
        assertEquals(listOf(4, 5, 6), engine.nextWordInputs.single())
    }

    @Test fun nullTextBeforeCursorFallsBack() {
        var opens = 0
        val dictionary = dictionary(
            environment = FakeEnvironment(contextText = null),
            openModel = { opens++; FakeEngine() },
        )

        assertNull(suggestionsFor(dictionary))
        assertEquals(0, opens)
    }

    @Test fun closeClosesTheModel() {
        val engine = FakeEngine()
        val dictionary = dictionary(engine = engine)

        assertNotNull(suggestionsFor(dictionary))
        dictionary.close()

        assertTrue(engine.closed)
        assertNull(suggestionsFor(dictionary))
    }
}
