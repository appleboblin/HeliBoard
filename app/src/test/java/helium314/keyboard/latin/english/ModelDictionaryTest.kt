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
import helium314.keyboard.model.Tap
import helium314.keyboard.model.WordScore
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import java.io.FileNotFoundException
import java.util.Collections
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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
    private lateinit var holder: EnglishModelHolder

    private class FakeEnvironment(
        var contextText: CharSequence? = "I am going to the ",
        var zhuyinActive: Boolean = false,
        var composingWord: Boolean = false,
        var tapPoints: List<ModelTapPoint> = emptyList(),
        mainWords: Set<String> = emptySet(),
        userHistoryWords: Set<String> = emptySet(),
    ) : TestEnglishModelEnvironment() {
        var maxCharsRequested: Int? = null
        var mappedPointers: InputPointers? = null
        val readyCount = java.util.concurrent.atomic.AtomicInteger(0)

        init {
            setMainWords(*mainWords.toTypedArray())
            setUserHistoryWords(*userHistoryWords.toTypedArray())
        }

        override fun textBeforeCursor(maxChars: Int): CharSequence? {
            maxCharsRequested = maxChars
            return contextText
        }

        override fun isZhuyinActive(): Boolean = zhuyinActive

        override fun isComposingWord(): Boolean = composingWord

        override fun mapTaps(pointers: InputPointers): List<ModelTapPoint> {
            mappedPointers = pointers
            return tapPoints
        }

        override fun onEnglishModelWordsReady() {
            readyCount.incrementAndGet()
        }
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
        val tapInputs = mutableListOf<ModelTapPoint>()
        val nextWordInputs = mutableListOf<List<Int>>()
        val nextWordTaps = mutableListOf<List<Tap>>()

        @Volatile
        var closed = false

        override fun tokenize(text: String): IntArray {
            tokenizeInputs += text
            return tokenIds
        }

        override fun tap(x: Float, y: Float): Tap {
            tapInputs += ModelTapPoint(x, y)
            return Tap(intArrayOf(x.toInt(), y.toInt()), floatArrayOf(0.75f, 0.25f))
        }

        override fun nextWords(contextIds: IntArray, taps: List<Tap>): List<WordScore> {
            nextWordInputs += contextIds.toList()
            nextWordTaps += taps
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
        holder = EnglishModelHolder()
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
        modelHolder: EnglishModelHolder = holder,
        settingsProvider: (() -> SettingsValues?)? = null,
        searchExecutor: Executor? = null,
    ): ModelDictionary {
        val provider = settingsProvider ?: { settings }
        return if (searchExecutor == null) {
            ModelDictionary(
                locale = locale,
                environmentProvider = { environment },
                openModel = openModel,
                settingsProvider = provider,
                holder = modelHolder,
            )
        } else {
            ModelDictionary(
                locale = locale,
                environmentProvider = { environment },
                openModel = openModel,
                settingsProvider = provider,
                holder = modelHolder,
                searchExecutor = searchExecutor,
            )
        }
    }

    private val defaultComposedData = ComposedData(InputPointers(1), false, "")

    private fun suggestionsFor(
        dictionary: ModelDictionary,
        composedData: ComposedData = defaultComposedData,
    ): ArrayList<SuggestedWordInfo>? = dictionary.getSuggestions(
        composedData,
        NgramContext.EMPTY_PREV_WORDS_INFO,
        0L,
        SettingsValuesForSuggestion(false, false),
        0,
        1f,
        floatArrayOf(-1f),
    )

    private fun typedData(
        word: String,
        pointers: InputPointers = InputPointers(1),
    ) = ComposedData(pointers, false, word)

    private fun awaitSuggestions(
        dictionary: ModelDictionary,
        composedData: ComposedData = defaultComposedData,
    ): ArrayList<SuggestedWordInfo>? {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (true) {
            val result = suggestionsFor(dictionary, composedData)
            if (result != null || System.nanoTime() >= deadline) return result
            Thread.sleep(2)
        }
    }

    private fun awaitCondition(timeoutMillis: Long = 5000, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            if (System.nanoTime() >= deadline) return false
            Thread.sleep(2)
        }
        return true
    }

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

    @Test fun typedWordWithoutTapsAndBatchModeReturnNothingAndDoNotOpenModel() {
        var opens = 0
        val dictionary = dictionary(openModel = { opens++; FakeEngine() })

        assertNull(suggestionsFor(dictionary, ComposedData(InputPointers(1), false, "hel")))
        assertNull(suggestionsFor(dictionary, ComposedData(InputPointers(1), true, "")))
        assertEquals(0, opens)
    }

    @Test fun missingOrFailedModelFallsBackAndLogsOnceWithoutTypedText() {
        val secretText = "secret words typed in the field"
        val environment = FakeEnvironment(contextText = secretText)
        val openCalled = CountDownLatch(1)
        var opens = 0
        val dictionary = dictionary(
            environment = environment,
            openModel = {
                opens++
                openCalled.countDown()
                throw FileNotFoundException("english_model/model-q6_k.gguf")
            },
        )

        assertNull(suggestionsFor(dictionary))
        assertTrue(openCalled.await(5, TimeUnit.SECONDS))
        assertTrue(awaitCondition { dictionaryLogs().isNotEmpty() })
        assertNull(suggestionsFor(dictionary))
        assertEquals(1, opens)

        val logs = dictionaryLogs()
        assertEquals(1, logs.size, logs.joinToString("\n") { it.msg })
        val loggedText = logs.joinToString("\n") { "${it.msg}\n${it.throwable?.stackTraceToString().orEmpty()}" }
        assertFalse(loggedText.contains(secretText), loggedText)
    }

    @Test fun unsupportedAbiLinkageErrorFallsBack() {
        val openCalled = CountDownLatch(1)
        val dictionary = dictionary(
            openModel = {
                openCalled.countDown()
                throw UnsatisfiedLinkError("liblatinime_model.so")
            },
        )

        assertNull(suggestionsFor(dictionary))
        assertTrue(openCalled.await(5, TimeUnit.SECONDS))
        assertTrue(awaitCondition { dictionaryLogs().isNotEmpty() })
        assertNull(suggestionsFor(dictionary))
        assertEquals(1, dictionaryLogs().size)
    }

    @Test fun modelWordsArePredictionsJustBelowUserHistoryScores() {
        val engine = FakeEngine()
        val dictionary = dictionary(engine = engine)

        val suggestions = assertNotNull(awaitSuggestions(dictionary))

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

        assertNotNull(awaitSuggestions(dictionary))

        assertEquals(listOf("I am going to the"), engine.tokenizeInputs)
        assertEquals((9..40).toList(), engine.nextWordInputs.single())
        assertEquals(ModelDictionary.MAX_CONTEXT_CHARS, environment.maxCharsRequested)
    }

    @Test fun contextRequestIsCappedAt256Characters() {
        val environment = FakeEnvironment(contextText = "hi")
        val dictionary = dictionary(environment = environment)

        assertNotNull(awaitSuggestions(dictionary))

        assertEquals(256, environment.maxCharsRequested)
    }

    @Test fun shortContextIsKeptWhole() {
        val engine = FakeEngine(tokenIds = intArrayOf(4, 5, 6))
        val dictionary = dictionary(
            environment = FakeEnvironment(contextText = "hi"),
            engine = engine,
        )

        assertNotNull(awaitSuggestions(dictionary))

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

        assertNotNull(awaitSuggestions(dictionary))
        dictionary.close()

        assertTrue(engine.closed)
        assertNull(suggestionsFor(dictionary))
    }

    @Test fun twoDictionariesShareOneEngineAndOneLoad() {
        val engine = FakeEngine()
        val loadStarted = CountDownLatch(1)
        val releaseLoad = CountDownLatch(1)
        var opens = 0
        val openModel = {
            opens++
            loadStarted.countDown()
            assertTrue(releaseLoad.await(5, TimeUnit.SECONDS), "load was not released")
            engine
        }
        val modelSettings = settings()
        val first = dictionary(
            locale = Locale.US,
            settings = modelSettings,
            openModel = openModel,
        )
        val second = dictionary(
            locale = Locale.UK,
            settings = modelSettings,
            openModel = openModel,
        )

        first.startLoadingIfEnabled()
        second.startLoadingIfEnabled()
        assertTrue(loadStarted.await(5, TimeUnit.SECONDS))
        assertNull(suggestionsFor(first))
        assertNull(suggestionsFor(second))
        assertEquals(1, opens)

        releaseLoad.countDown()
        val firstSuggestions = assertNotNull(awaitSuggestions(first))
        val secondSuggestions = assertNotNull(awaitSuggestions(second))
        assertEquals(listOf("end", "next", "right"), firstSuggestions.map { it.word })
        assertEquals(listOf("end", "next", "right"), secondSuggestions.map { it.word })
        assertEquals(1, opens)

        first.close()
        assertFalse(engine.closed)
        assertNotNull(awaitSuggestions(second))
        second.close()
        assertTrue(engine.closed)
    }

    @Test fun getSuggestionsDoesNotBlockWhileSlowLoadRuns() {
        val loadStarted = CountDownLatch(1)
        val releaseLoad = CountDownLatch(1)
        val engine = FakeEngine()
        val dictionary = dictionary(
            openModel = {
                loadStarted.countDown()
                assertTrue(releaseLoad.await(2, TimeUnit.SECONDS), "load was not released")
                engine
            },
        )

        val firstStart = System.nanoTime()
        assertNull(suggestionsFor(dictionary))
        val firstMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - firstStart)
        assertTrue(loadStarted.await(5, TimeUnit.SECONDS))
        assertTrue(firstMillis < 500, "getSuggestions blocked for $firstMillis ms")

        val secondStart = System.nanoTime()
        assertNull(suggestionsFor(dictionary))
        val secondMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - secondStart)
        assertTrue(secondMillis < 500, "getSuggestions blocked for $secondMillis ms while loading")
        assertTrue(engine.tokenizeInputs.isEmpty())

        releaseLoad.countDown()
        assertNotNull(awaitSuggestions(dictionary))
        assertEquals(listOf("I am going to the"), engine.tokenizeInputs)
    }

    @Test fun closeReturnsWhileSlowSearchRuns() {
        val searchStarted = CountDownLatch(1)
        val releaseSearch = CountDownLatch(1)
        val closed = AtomicBoolean(false)
        val engine = object : EnglishModelEngine {
            override fun tokenize(text: String): IntArray = intArrayOf(1, 2, 3)

            override fun tap(x: Float, y: Float): Tap = Tap(intArrayOf(1), floatArrayOf(1f))

            override fun nextWords(contextIds: IntArray, taps: List<Tap>): List<WordScore> {
                searchStarted.countDown()
                assertTrue(releaseSearch.await(30, TimeUnit.SECONDS), "search was not released")
                return listOf(WordScore("end", -0.1))
            }

            override fun close() {
                closed.set(true)
            }
        }
        val dictionary = dictionary(openModel = { engine })
        val result = arrayOfNulls<ArrayList<SuggestedWordInfo>>(1)
        val searchThread = Thread {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
            while (System.nanoTime() < deadline && searchStarted.count > 0) {
                result[0] = suggestionsFor(dictionary)
                if (searchStarted.count == 0L) break
                Thread.sleep(2)
            }
        }.apply { start() }

        assertTrue(searchStarted.await(30, TimeUnit.SECONDS), "the search did not start")
        val start = System.nanoTime()
        dictionary.close()
        val closeMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        assertTrue(closeMillis < 500, "close blocked for $closeMillis ms during a search")
        assertFalse(closed.get(), "close closed the engine while a search was still running")

        releaseSearch.countDown()
        searchThread.join(30_000)
        assertFalse(searchThread.isAlive, "the search thread did not finish")
        assertTrue(
            awaitCondition(30_000) { closed.get() },
            "the engine was not closed after the search was released",
        )
    }

    @Test fun closeReturnsWhileSlowLoadRuns() {
        val loadStarted = CountDownLatch(1)
        val releaseLoad = CountDownLatch(1)
        val engine = FakeEngine()
        val dictionary = dictionary(
            openModel = {
                loadStarted.countDown()
                assertTrue(releaseLoad.await(5, TimeUnit.SECONDS), "load was not released")
                engine
            },
        )

        dictionary.startLoadingIfEnabled()
        assertTrue(loadStarted.await(5, TimeUnit.SECONDS))
        val start = System.nanoTime()
        dictionary.close()
        val closeMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        assertTrue(closeMillis < 500, "close blocked for $closeMillis ms during a load")
        assertFalse(engine.closed)

        releaseLoad.countDown()
        assertTrue(awaitCondition { engine.closed }, "the cancelled load did not close the engine")
    }

    @Test fun getSuggestionsReturnsWithoutWaitingForSlowSearchAndWordsArriveLater() {
        val environment = FakeEnvironment()
        val engine = object : EnglishModelEngine {
            override fun tokenize(text: String): IntArray = intArrayOf(1, 2, 3)

            override fun tap(x: Float, y: Float): Tap = Tap(intArrayOf(1), floatArrayOf(1f))

            override fun nextWords(contextIds: IntArray, taps: List<Tap>): List<WordScore> {
                Thread.sleep(2000)
                return listOf(WordScore("end", -0.1), WordScore("next", -1.0))
            }

            override fun close() {}
        }
        val dictionary = dictionary(environment = environment, openModel = { engine })

        val start = System.nanoTime()
        assertNull(suggestionsFor(dictionary))
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        assertTrue(elapsedMillis < 500, "getSuggestions waited $elapsedMillis ms for the model")
        assertEquals(0, environment.readyCount.get())

        assertTrue(
            awaitCondition(5000) { environment.readyCount.get() == 1 },
            "the model words never became ready",
        )
        val suggestions = assertNotNull(suggestionsFor(dictionary))
        assertEquals(listOf("end", "next"), suggestions.map { it.word })
    }

    @Test fun searchOvertakenByNextKeyIsDroppedAndCancelled() {
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val cancels = java.util.concurrent.atomic.AtomicInteger(0)
        val engine = object : EnglishModelEngine {
            override fun tokenize(text: String): IntArray = intArrayOf(1, 2, 3)

            override fun tap(x: Float, y: Float): Tap = Tap(intArrayOf(1), floatArrayOf(1f))

            override fun nextWords(contextIds: IntArray, taps: List<Tap>): List<WordScore> {
                if (calls.getAndIncrement() == 0) {
                    firstStarted.countDown()
                    assertTrue(releaseFirst.await(5, TimeUnit.SECONDS), "first search was not released")
                    return listOf(WordScore("stale", -0.1))
                }
                return listOf(WordScore("fresh", -0.1))
            }

            override fun cancelSearch() {
                cancels.incrementAndGet()
            }

            override fun close() {}
        }
        val environment = FakeEnvironment(contextText = "I am going to the ")
        val dictionary = dictionary(environment = environment, openModel = { engine })

        assertNull(suggestionsFor(dictionary))
        assertTrue(firstStarted.await(5, TimeUnit.SECONDS))

        // The next key makes the old next-word answer obsolete.
        assertNull(suggestionsFor(dictionary, ComposedData(InputPointers(1), false, "t")))
        assertEquals(1, cancels.get())

        releaseFirst.countDown()
        environment.contextText = "The weather is really "
        assertNull(suggestionsFor(dictionary))
        assertTrue(
            awaitCondition(5000) { suggestionsFor(dictionary)?.map { it.word } == listOf("fresh") },
            "the new search's words never arrived",
        )
        Thread.sleep(100)
        assertEquals(1, environment.readyCount.get(), "the dropped search notified the strip")
        assertTrue(calls.get() >= 2)
    }

    @Test fun searchLogsOneTimedLineWithoutTypedText() {
        val secretText = "secret words typed in the field"
        val environment = FakeEnvironment(contextText = "$secretText ")
        val dictionary = dictionary(environment = environment, engine = FakeEngine())

        assertNotNull(awaitSuggestions(dictionary))
        assertTrue(awaitCondition { dictionaryLogs().isNotEmpty() })
        val logs = dictionaryLogs()
        assertEquals(1, logs.size, logs.joinToString("\n") { it.msg })
        assertTrue(logs.single().msg.contains(" ms"), logs.single().msg)
        val loggedText = logs.joinToString("\n") { "${it.msg}\n${it.throwable?.stackTraceToString().orEmpty()}" }
        assertFalse(loggedText.contains(secretText), loggedText)
        assertFalse(loggedText.contains("secret"), loggedText)
    }

    @Test fun cancelSearchOnlyCancelsMatchingSearchId() {
        val searchStarted = CountDownLatch(1)
        val releaseSearch = CountDownLatch(1)
        val cancelCalls = AtomicInteger(0)
        val engine = object : EnglishModelEngine {
            override fun tokenize(text: String): IntArray = intArrayOf(1, 2, 3)

            override fun tap(x: Float, y: Float): Tap = Tap(intArrayOf(1), floatArrayOf(1f))

            override fun nextWords(contextIds: IntArray, taps: List<Tap>): List<WordScore> {
                searchStarted.countDown()
                assertTrue(releaseSearch.await(5, TimeUnit.SECONDS), "search was not released")
                return listOf(WordScore("end", -0.1))
            }

            override fun cancelSearch() {
                cancelCalls.incrementAndGet()
            }

            override fun close() {}
        }
        holder.retain()
        holder.start { engine }
        assertTrue(awaitCondition { holder.withEngine { true } == true }, "the engine never loaded")

        val outcome = arrayOfNulls<EnglishModelHolder.SearchOutcome<List<WordScore>>>(1)
        val search = Thread {
            outcome[0] = holder.runSearch(
                searchId = 11L,
                openModel = { engine },
                cancelled = { false },
                canRestart = { true },
            ) { model -> model.nextWords(intArrayOf(1, 2, 3), emptyList()) }
        }.apply { start() }
        assertTrue(searchStarted.await(5, TimeUnit.SECONDS))

        holder.cancelSearch(12L)
        assertEquals(0, cancelCalls.get(), "a stale search id cancelled the current search")
        holder.cancelSearch(11L)
        assertEquals(1, cancelCalls.get())

        releaseSearch.countDown()
        search.join(5000)
        assertFalse(search.isAlive)
        assertTrue(outcome[0] is EnglishModelHolder.SearchOutcome.Done)
        holder.releaseOwner()
    }

    @Test fun releaseDuringRunningSearchThenCancelDoesNotRaceCloseOrCancelNextSearch() {
        val first = object : EnglishModelEngine {
            val searchStarted = CountDownLatch(1)
            val releaseSearch = CountDownLatch(1)
            val cancelStarted = CountDownLatch(1)
            val releaseCancel = CountDownLatch(1)

            @Volatile
            var closed = false

            @Volatile
            var cancelSawClosed = false

            override fun tokenize(text: String): IntArray = intArrayOf(1, 2, 3)

            override fun tap(x: Float, y: Float): Tap = Tap(intArrayOf(1), floatArrayOf(1f))

            override fun nextWords(contextIds: IntArray, taps: List<Tap>): List<WordScore> {
                searchStarted.countDown()
                assertTrue(releaseSearch.await(5, TimeUnit.SECONDS), "search was not released")
                return listOf(WordScore("end", -0.1))
            }

            override fun cancelSearch() {
                cancelStarted.countDown()
                assertTrue(releaseCancel.await(5, TimeUnit.SECONDS), "cancel was not released")
                if (closed) cancelSawClosed = true
            }

            override fun close() {
                closed = true
            }
        }
        val second = object : EnglishModelEngine {
            val cancelCalls = AtomicInteger(0)

            @Volatile
            var closed = false

            override fun tokenize(text: String): IntArray = intArrayOf(4, 5, 6)

            override fun tap(x: Float, y: Float): Tap = Tap(intArrayOf(1), floatArrayOf(1f))

            override fun nextWords(contextIds: IntArray, taps: List<Tap>): List<WordScore> =
                listOf(WordScore("next", -0.1))

            override fun cancelSearch() {
                cancelCalls.incrementAndGet()
            }

            override fun close() {
                closed = true
            }
        }
        val opens = AtomicInteger(0)
        val openModel = {
            if (opens.getAndIncrement() == 0) first as EnglishModelEngine else second
        }
        val runEnvironment = FakeEnvironment(contextText = "I am going to the ")
        val running = dictionary(
            settings = settings(useModel = true),
            environment = runEnvironment,
            openModel = openModel,
        )
        val off = dictionary(
            settings = settings(useModel = false),
            environment = FakeEnvironment(),
            openModel = { error("setting off must not open the model") },
        )
        assertNull(suggestionsFor(running))
        assertTrue(first.searchStarted.await(5, TimeUnit.SECONDS))

        // Setting off on another English group releases the shared holder.
        assertNull(suggestionsFor(off))

        val canceller = Thread {
            suggestionsFor(running, ComposedData(InputPointers(1), false, "t"))
        }.apply { start() }
        assertTrue(first.cancelStarted.await(5, TimeUnit.SECONDS))
        first.releaseSearch.countDown()
        // Let the search finish; with the old code it closes the engine while
        // cancelSearch is still blocked.
        awaitCondition(500) { first.closed }
        first.releaseCancel.countDown()
        canceller.join(5000)
        assertFalse(canceller.isAlive)
        assertFalse(first.cancelSawClosed, "cancelSearch ran after the engine closed")
        assertTrue(awaitCondition { first.closed }, "the engine was never closed")

        runEnvironment.contextText = "The weather is really "
        val nextWords = assertNotNull(awaitSuggestions(running))
        assertEquals(listOf("next"), nextWords.map { it.word })
        assertEquals(0, second.cancelCalls.get(), "the stale cancel hit the next search")
        assertEquals(2, opens.get())
        assertFalse(second.closed)
        running.close()
        off.close()
        assertTrue(second.closed)
    }

    @Test fun queuedSearchAfterReleaseRestartsTheLoad() {
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val opens = AtomicInteger(0)
        val openModel: () -> EnglishModelEngine = {
            val index = opens.getAndIncrement()
            object : EnglishModelEngine {
                override fun tokenize(text: String): IntArray = intArrayOf(1, 2, 3)

                override fun tap(x: Float, y: Float): Tap = Tap(intArrayOf(1), floatArrayOf(1f))

                override fun nextWords(contextIds: IntArray, taps: List<Tap>): List<WordScore> {
                    if (index == 0) {
                        firstStarted.countDown()
                        assertTrue(
                            releaseFirst.await(5, TimeUnit.SECONDS),
                            "the first search was not released",
                        )
                    }
                    return listOf(WordScore("end", -0.1))
                }

                override fun close() {}
            }
        }
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "queued-search-test").apply { isDaemon = true }
        }
        val firstEnvironment = FakeEnvironment(contextText = "I am going to the ")
        val secondEnvironment = FakeEnvironment(contextText = "The weather is really ")
        val first = dictionary(
            environment = firstEnvironment,
            openModel = openModel,
            searchExecutor = executor,
        )
        val second = dictionary(
            environment = secondEnvironment,
            openModel = openModel,
            searchExecutor = executor,
        )
        try {
            assertNull(suggestionsFor(first))
            assertTrue(firstStarted.await(5, TimeUnit.SECONDS))
            // The second search queues behind the first on the one worker.
            assertNull(suggestionsFor(second))
            holder.releaseEngine()
            releaseFirst.countDown()

            assertTrue(
                awaitCondition { secondEnvironment.readyCount.get() == 1 },
                "the queued search did not restart the load and notify the strip",
            )
            val suggestions = assertNotNull(suggestionsFor(second))
            assertEquals(listOf("end"), suggestions.map { it.word })
            assertEquals(2, opens.get())
        } finally {
            releaseFirst.countDown()
            executor.shutdownNow()
            first.close()
            second.close()
        }
    }

    @Test fun contextKeyKeepsNewlineAndTrailingSpacesOnlyAreDropped() {
        val engine = FakeEngine()
        val environment = FakeEnvironment(contextText = "I am going to the\n")
        val dictionary = dictionary(environment = environment, engine = engine)

        assertNotNull(awaitSuggestions(dictionary))
        assertEquals(listOf("I am going to the\n"), engine.tokenizeInputs)

        environment.contextText = "I am going to the "
        assertNotNull(awaitSuggestions(dictionary))
        assertEquals(
            listOf("I am going to the\n", "I am going to the"),
            engine.tokenizeInputs,
            "a newline context was reused from the trailing-space cache entry",
        )
    }

    @Test fun typedWordSendsMappedTapsAndTextBeforeWord() {
        val tapPoints = listOf(
            ModelTapPoint(1.5f, 0.5f),
            ModelTapPoint(2.5f, 0.5f),
            ModelTapPoint(3.5f, 0.5f),
        )
        val pointers = InputPointers(3).apply {
            addPointer(10, 20, 0, 0)
            addPointer(30, 40, 0, 0)
            addPointer(50, 60, 0, 0)
        }
        val engine = FakeEngine()
        val environment = FakeEnvironment(
            contextText = "I am going to the teh",
            tapPoints = tapPoints,
            mainWords = setOf("end", "next", "right"),
        )
        val dictionary = dictionary(environment = environment, engine = engine)

        val suggestions = assertNotNull(
            awaitSuggestions(dictionary, typedData("teh", pointers))
        )

        assertEquals(listOf("end", "next", "right"), suggestions.map { it.word })
        assertEquals(listOf("I am going to the"), engine.tokenizeInputs)
        assertEquals(listOf(1, 2, 3), engine.nextWordInputs.single())
        assertEquals(environment.mappedPointers, pointers)
        assertEquals(tapPoints, engine.tapInputs)
        val taps = engine.nextWordTaps.single()
        assertEquals(3, taps.size)
        assertEquals(listOf(1, 2, 3), taps.map { it.letterIds[0] })
        assertEquals(listOf(0, 0, 0), taps.map { it.letterIds[1] })
        assertTrue(taps.all { it.weights[0] == 0.75f && it.weights[1] == 0.25f })
    }

    @Test fun typedWordLowercasesSentenceCaseWordsAndDropsTypedWordAndDuplicates() {
        val engine = FakeEngine(
            words = listOf(
                WordScore("Tommorow", -0.1),
                WordScore("Because", -0.2),
                WordScore("because", -0.3),
                WordScore("Tomorrow", -0.4),
                WordScore("to morrow", -0.5),
                WordScore("MultiCaps", -0.6),
                WordScore("iPhone", -0.7),
                WordScore("USA", -0.8),
                WordScore("Tomorrow", -0.9),
            ),
        )
        val environment = FakeEnvironment(
            contextText = "I am going to the tommorow",
            tapPoints = List(8) { ModelTapPoint(it.toFloat(), 1f) },
            mainWords = setOf("because", "tomorrow", "to morrow", "MultiCaps", "iPhone", "USA"),
        )
        val dictionary = dictionary(environment = environment, engine = engine)

        val suggestions = assertNotNull(
            awaitSuggestions(dictionary, typedData("tommorow"))
        )

        assertEquals(
            listOf("because", "tomorrow", "to morrow", "MultiCaps", "iPhone", "USA"),
            suggestions.map { it.word },
        )
    }

    @Test fun typedWordWithCapitalKeepsModelCasingButDropsTypedWordAndDuplicates() {
        val engine = FakeEngine(
            words = listOf(
                WordScore("Teh", -0.1),
                WordScore("The", -0.2),
                WordScore("the", -0.3),
                WordScore("The", -0.4),
            ),
        )
        val environment = FakeEnvironment(
            contextText = "I am going to the Teh",
            tapPoints = listOf(ModelTapPoint(1f, 1f)),
            mainWords = setOf("the"),
        )
        val dictionary = dictionary(environment = environment, engine = engine)

        val suggestions = assertNotNull(
            awaitSuggestions(dictionary, typedData("Teh"))
        )

        assertEquals(listOf("The", "the"), suggestions.map { it.word })
    }

    @Test fun nextWordPredictionsKeepModelCasing() {
        val engine = FakeEngine(
            words = listOf(
                WordScore("Because", -0.1),
                WordScore("Tomorrow", -0.2),
            ),
        )
        val dictionary = dictionary(
            environment = FakeEnvironment(contextText = "I am going to the "),
            engine = engine,
        )

        val suggestions = assertNotNull(awaitSuggestions(dictionary))

        assertEquals(listOf("Because", "Tomorrow"), suggestions.map { it.word })
    }

    @Test fun typedWordDropsUnknownModelWords() {
        val engine = FakeEngine(
            words = listOf(
                WordScore("tomatories", -0.1),
                WordScore("tomorrow", -0.2),
            ),
        )
        val environment = FakeEnvironment(
            contextText = "I am going to the tommorow",
            tapPoints = listOf(ModelTapPoint(1f, 1f)),
            mainWords = setOf("tomorrow"),
        )
        val dictionary = dictionary(environment = environment, engine = engine)

        val suggestions = assertNotNull(
            awaitSuggestions(dictionary, typedData("tommorow"))
        )

        assertEquals(listOf("tomorrow"), suggestions.map { it.word })
        assertEquals(listOf("tomatories", "tomorrow"), environment.getWordQueries())
        assertTrue(
            environment.getWordQueryThreads().none { it == Thread.currentThread().name },
            "dictionary check ran on the calling thread: ${environment.getWordQueryThreads()}",
        )
    }

    @Test fun typedWordKeepsKnownWords() {
        val engine = FakeEngine(
            words = listOf(
                WordScore("Tomorrow", -0.1),
                WordScore("tomatories", -0.2),
                WordScore("today", -0.3),
            ),
        )
        val environment = FakeEnvironment(
            contextText = "I am going to the tommorow",
            tapPoints = listOf(ModelTapPoint(1f, 1f)),
            mainWords = setOf("tomorrow", "today"),
        )
        val dictionary = dictionary(environment = environment, engine = engine)

        val suggestions = assertNotNull(
            awaitSuggestions(dictionary, typedData("tommorow"))
        )

        assertEquals(listOf("tomorrow", "today"), suggestions.map { it.word })
    }

    @Test fun typedWordKeepsSentenceCaseWordWhenLowercaseIsKnown() {
        val engine = FakeEngine(
            words = listOf(
                WordScore("The", -0.1),
                WordScore("Tomatories", -0.2),
            ),
        )
        val environment = FakeEnvironment(
            contextText = "I am going to the Teh",
            tapPoints = listOf(ModelTapPoint(1f, 1f)),
            mainWords = setOf("the"),
        )
        val dictionary = dictionary(environment = environment, engine = engine)

        val suggestions = assertNotNull(
            awaitSuggestions(dictionary, typedData("Teh"))
        )

        assertEquals(listOf("The"), suggestions.map { it.word })
    }

    @Test fun typedWordKeepsWordKnownOnlyToUserHistory() {
        val engine = FakeEngine(
            words = listOf(
                WordScore("zqxj", -0.1),
                WordScore("tomatories", -0.2),
            ),
        )
        val environment = FakeEnvironment(
            contextText = "I am going to the teh",
            tapPoints = listOf(ModelTapPoint(1f, 1f)),
            userHistoryWords = setOf("zqxj"),
        )
        val dictionary = dictionary(environment = environment, engine = engine)

        val suggestions = assertNotNull(
            awaitSuggestions(dictionary, typedData("teh"))
        )

        assertEquals(listOf("zqxj"), suggestions.map { it.word })
    }

    @Test fun nextWordPredictionsAreNotFilteredByDictionaries() {
        val engine = FakeEngine(
            words = listOf(
                WordScore("Tomatories", -0.1),
                WordScore("tomorrow", -0.2),
            ),
        )
        val environment = FakeEnvironment(
            contextText = "I am going to the teh",
            tapPoints = listOf(ModelTapPoint(1f, 1f)),
            mainWords = setOf("tomorrow"),
        )
        val dictionary = dictionary(environment = environment, engine = engine)

        val typed = assertNotNull(awaitSuggestions(dictionary, typedData("teh")))
        assertEquals(listOf("tomorrow"), typed.map { it.word })
        val queriesAfterTyped = environment.getWordQueries().size

        environment.contextText = "I am going to the "
        val nextWords = assertNotNull(awaitSuggestions(dictionary))
        assertEquals(listOf("Tomatories", "tomorrow"), nextWords.map { it.word })
        assertEquals(queriesAfterTyped, environment.getWordQueries().size)
    }

    @Test fun typedWordWithoutMappedTapsReturnsNothingAndDoesNotOpenModel() {
        var opens = 0
        val dictionary = dictionary(
            environment = FakeEnvironment(
                contextText = "I am going to the teh",
                tapPoints = emptyList(),
            ),
            openModel = { opens++; FakeEngine() },
        )

        assertNull(suggestionsFor(dictionary, typedData("teh")))

        assertEquals(0, opens)
    }

    @Test fun typedSearchKeyIncludesTapPositions() {
        val engine = FakeEngine(words = listOf(WordScore("first", -0.1)))
        val environment = FakeEnvironment(
            contextText = "I am going to the teh",
            tapPoints = listOf(ModelTapPoint(4f, 1f)),
            mainWords = setOf("first", "second"),
        )
        val dictionary = dictionary(environment = environment, engine = engine)

        val first = assertNotNull(awaitSuggestions(dictionary, typedData("teh")))
        assertEquals(listOf("first"), first.map { it.word })

        environment.tapPoints = listOf(ModelTapPoint(5f, 1f))
        engine.words = listOf(WordScore("second", -0.1))
        val second = assertNotNull(awaitSuggestions(dictionary, typedData("teh")))

        assertEquals(listOf("second"), second.map { it.word })
        assertEquals(listOf(4f, 5f), engine.tapInputs.map { it.x })
        assertEquals(2, engine.nextWordTaps.size)
    }

    @Test fun typedSearchCapsTapsAt24() {
        val environment = FakeEnvironment(
            contextText = "I am going to the abcdefghijklmnopqrstuvwxyz",
            tapPoints = List(30) { ModelTapPoint(it.toFloat(), 1f) },
            mainWords = setOf("end", "next", "right"),
        )
        val engine = FakeEngine()
        val dictionary = dictionary(environment = environment, engine = engine)

        assertNotNull(awaitSuggestions(dictionary, typedData("abcdefghijklmnopqrstuvwxyz")))

        assertEquals(24, engine.tapInputs.size)
        assertEquals(24, engine.nextWordTaps.single().size)
    }

    @Test fun typedKeyCancelsPreviousSearchAndDropsItsAnswer() {
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val calls = AtomicInteger(0)
        val cancels = AtomicInteger(0)
        val engine = object : EnglishModelEngine {
            override fun tokenize(text: String): IntArray = intArrayOf(1, 2, 3)

            override fun tap(x: Float, y: Float): Tap =
                Tap(intArrayOf(x.toInt()), floatArrayOf(1f))

            override fun nextWords(contextIds: IntArray, taps: List<Tap>): List<WordScore> {
                if (calls.getAndIncrement() == 0) {
                    firstStarted.countDown()
                    assertTrue(releaseFirst.await(5, TimeUnit.SECONDS), "first search was not released")
                    return listOf(WordScore("stale", -0.1))
                }
                return listOf(WordScore("fresh", -0.1))
            }

            override fun cancelSearch() {
                cancels.incrementAndGet()
            }

            override fun close() {}
        }
        val environment = FakeEnvironment(
            contextText = "I am going to the te",
            tapPoints = listOf(ModelTapPoint(1f, 1f)),
            mainWords = setOf("stale", "fresh"),
        )
        val dictionary = dictionary(environment = environment, openModel = { engine })

        assertNull(suggestionsFor(dictionary, typedData("te")))
        assertTrue(firstStarted.await(5, TimeUnit.SECONDS))

        environment.contextText = "I am going to the teh"
        environment.tapPoints = listOf(ModelTapPoint(1f, 1f), ModelTapPoint(2f, 1f))
        assertNull(suggestionsFor(dictionary, typedData("teh")))
        assertEquals(1, cancels.get())

        releaseFirst.countDown()
        assertTrue(
            awaitCondition(5000) {
                suggestionsFor(dictionary, typedData("teh"))?.map { it.word } == listOf("fresh")
            },
            "the new typed search's words never arrived",
        )
        Thread.sleep(100)
        assertEquals(1, environment.readyCount.get(), "the dropped typed search notified the strip")
    }

    @Test fun nextWordQueryWhileComposingDoesNotStartOrCancelTypedSearch() {
        val searchStarted = CountDownLatch(1)
        val releaseSearch = CountDownLatch(1)
        val cancels = AtomicInteger(0)
        val nextWordCalls = AtomicInteger(0)
        val engine = object : EnglishModelEngine {
            override fun tokenize(text: String): IntArray = intArrayOf(1, 2, 3)

            override fun tap(x: Float, y: Float): Tap =
                Tap(intArrayOf(x.toInt()), floatArrayOf(1f))

            override fun nextWords(contextIds: IntArray, taps: List<Tap>): List<WordScore> {
                nextWordCalls.incrementAndGet()
                searchStarted.countDown()
                assertTrue(releaseSearch.await(5, TimeUnit.SECONDS), "search was not released")
                return listOf(WordScore("the", -0.1))
            }

            override fun cancelSearch() {
                cancels.incrementAndGet()
            }

            override fun close() {}
        }
        val environment = FakeEnvironment(
            contextText = "teh",
            composingWord = true,
            tapPoints = listOf(ModelTapPoint(1f, 1f), ModelTapPoint(2f, 1f), ModelTapPoint(3f, 1f)),
            mainWords = setOf("the"),
        )
        val dictionary = dictionary(environment = environment, openModel = { engine })

        assertNull(suggestionsFor(dictionary, typedData("teh")))
        assertTrue(searchStarted.await(5, TimeUnit.SECONDS))

        // Suggest's auxiliary empty-word next-word query while composing.
        val start = System.nanoTime()
        assertNull(suggestionsFor(dictionary))
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        assertTrue(elapsedMillis < 500, "the auxiliary next-word query blocked for $elapsedMillis ms")
        assertEquals(0, cancels.get(), "the auxiliary query cancelled the typed search")

        environment.composingWord = false
        releaseSearch.countDown()
        assertTrue(
            awaitCondition(5000) {
                suggestionsFor(dictionary, typedData("teh"))?.map { it.word } == listOf("the")
            },
            "the typed search's words did not arrive",
        )
        assertEquals(1, nextWordCalls.get(), "the auxiliary query started another search")
    }

    @Test fun typedSearchLogsOneTimedLineWithoutTypedText() {
        val secretText = "secretword"
        val environment = FakeEnvironment(
            contextText = secretText,
            tapPoints = listOf(ModelTapPoint(1f, 2f)),
            mainWords = setOf("end", "next", "right"),
        )
        val dictionary = dictionary(environment = environment, engine = FakeEngine())

        assertNotNull(awaitSuggestions(dictionary, typedData(secretText)))
        assertTrue(awaitCondition { dictionaryLogs().isNotEmpty() })
        val logs = dictionaryLogs()
        assertEquals(1, logs.size, logs.joinToString("\n") { it.msg })
        assertTrue(logs.single().msg.contains(" ms"), logs.single().msg)
        val loggedText = logs.joinToString("\n") { "${it.msg}\n${it.throwable?.stackTraceToString().orEmpty()}" }
        assertFalse(loggedText.contains(secretText), loggedText)
        assertFalse(loggedText.contains("secret"), loggedText)
    }

    @Test fun settingOffReleasesTheEngineAndTurningItOnReloads() {
        val engines = Collections.synchronizedList(mutableListOf<FakeEngine>())
        var useModel = true
        val dictionary = dictionary(
            settingsProvider = { settings(useModel = useModel) },
            openModel = { FakeEngine().also { engines += it } },
        )

        assertNotNull(awaitSuggestions(dictionary))
        assertEquals(1, engines.size)

        useModel = false
        assertNull(suggestionsFor(dictionary))
        assertTrue(engines[0].closed)

        useModel = true
        assertNotNull(awaitSuggestions(dictionary))
        assertEquals(2, engines.size)
        assertFalse(engines[1].closed)

        dictionary.close()
        assertTrue(engines[1].closed)
    }
}
