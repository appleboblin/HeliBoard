// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.english

import helium314.keyboard.latin.NgramContext
import helium314.keyboard.latin.common.ComposedData
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValues
import helium314.keyboard.latin.settings.SettingsValuesForSuggestion
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.model.WordScore
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * The `model` dictionary: English next-word suggestions from the bundled
 * native model.
 *
 * With nothing typed it asks the model for the words after the text before
 * the cursor (trailing space dropped, at most [MAX_CONTEXT_TOKENS] tokens) and
 * returns them as predictions once a background search finishes. While letters
 * are typed it asks the model for typo fixes and completions from the taps
 * mapped into the model's qwerty layout, with the text before the word as
 * context. For a typed word with no capitals, a model word whose only capital
 * is its first letter is lowercased, then the typed word and duplicates are
 * dropped. A typed-word result is kept only when HeliBoard's main dictionary
 * or user history already knows it (or knows its lowercase form for a
 * sentence-case word); next-word predictions keep the model's casing and are
 * not filtered. Model words get scores 199, 198 and 197 in model-score order.
 * Suggest merges them into the strip after HeliBoard's own first suggestion
 * (which stays in the autocorrection slot): a matching user-history or
 * personal-dictionary word stays ahead of the model, then the model's words in
 * model-score order, then the rest. With nothing typed, next words come first.
 * A model word is never the autocorrection candidate.
 *
 * Every other case falls back to no suggestions: setting off, model files
 * missing or failing their checksum or load, non-English locale, Zhuyin active,
 * password fields, and fields that turn off learning. Model load failure is
 * logged once without any typed text.
 *
 * Searches never run on the strip's synchronous path. A request returns
 * immediately, and the words are delivered on a later strip update when the
 * worker finishes. A new request or a typed letter cancels the earlier search
 * and drops its answer; one log line per search gives its time in ms and
 * nothing typed.
 *
 * The model itself lives in the process-wide [EnglishModelHolder], so every
 * English dictionary shares one engine and returns nothing until its
 * background load finishes.
 */
class ModelDictionary internal constructor(
    locale: Locale,
    private val environmentProvider: () -> EnglishModelEnvironment?,
    private val openModel: () -> EnglishModelEngine,
    private val settingsProvider: () -> SettingsValues? = { Settings.getValues() },
    private val holder: EnglishModelHolder = sharedHolder,
    private val searchExecutor: Executor = sharedSearchExecutor,
) : Dictionary(TYPE_MODEL, locale) {
    private val released = AtomicBoolean(false)
    @Volatile
    private var suggestionFailureLogged = false
    private val stateLock = Any()
    private var closed = false
    private var activeTask: SearchTask? = null
    private var activeRequest: SearchRequest? = null
    private var completedRequest: SearchRequest? = null
    private var completedWords: List<WordScore> = emptyList()

    private data class SearchRequest(
        val context: String,
        val taps: List<ModelTapPoint>,
        val typedWord: String,
    )

    private class SearchTask(val id: Long, val request: SearchRequest) {
        val cancelled = AtomicBoolean(false)
    }

    init {
        holder.retain()
    }

    /** Starts the background load now, when the setting is on and this is an English group. */
    fun startLoadingIfEnabled() {
        if (mLocale?.language != "en") return
        val settings = settingsProvider() ?: return
        if (!settings.mUseEnglishModel) {
            holder.releaseEngine()
            return
        }
        holder.start(openModel)
    }

    override fun getSuggestions(
        composedData: ComposedData?,
        ngramContext: NgramContext?,
        proximityInfoHandle: Long,
        settingsValuesForSuggestion: SettingsValuesForSuggestion?,
        sessionId: Int,
        weightForLocale: Float,
        inOutWeightOfLangModelVsSpatialModel: FloatArray?,
    ): ArrayList<SuggestedWordInfo>? {
        if (composedData == null || composedData.mIsBatchMode) {
            invalidateAll()
            return null
        }
        if (mLocale?.language != "en") {
            invalidateAll()
            return null
        }
        val settings = settingsProvider()
        if (settings == null) {
            invalidateAll()
            return null
        }
        if (!settings.mUseEnglishModel) {
            invalidateAll()
            holder.releaseEngine()
            return null
        }
        val inputAttributes = settings.mInputAttributes
        if (inputAttributes.mIsPasswordField || inputAttributes.mNoLearning) {
            invalidateAll()
            return null
        }
        val environment = environmentProvider()
        if (environment == null) {
            invalidateAll()
            return null
        }
        if (environment.isZhuyinActive()) {
            invalidateAll()
            return null
        }
        // Suggest asks for next words with an empty typed word while also
        // comparing a typed word's suggestions. Leave the typed-word search
        // alone instead of cancelling it or starting a competing next-word search.
        if (composedData.mTypedWord.isEmpty() && environment.isComposingWord()) {
            return null
        }
        val context = environment.textBeforeCursor(MAX_CONTEXT_CHARS)
        if (context == null) {
            invalidateAll()
            return null
        }
        val typedWord = composedData.mTypedWord
        val contextText = context.toString()
        val request = if (typedWord.isEmpty()) {
            SearchRequest(contextText, emptyList(), "")
        } else {
            val beforeWord = if (contextText.endsWith(typedWord)) {
                contextText.substring(0, contextText.length - typedWord.length)
            } else {
                contextText
            }
            val taps = environment.mapTaps(composedData.mInputPointers).take(MAX_TAPS)
            if (taps.isEmpty()) {
                invalidateAll()
                return null
            }
            SearchRequest(beforeWord, taps, typedWord)
        }
        holder.start(openModel)

        var taskToCancel: SearchTask? = null
        var taskToStart: SearchTask? = null
        val words: List<WordScore>? = synchronized(stateLock) {
            if (closed) {
                null
            } else if (completedRequest == request) {
                completedWords
            } else {
                completedRequest = null
                completedWords = emptyList()
                val current = activeTask
                if (current != null && activeRequest == request) {
                    null
                } else {
                    if (current != null) {
                        taskToCancel = current
                    }
                    val task = SearchTask(searchIds.incrementAndGet(), request)
                    activeTask = task
                    activeRequest = request
                    taskToStart = task
                    null
                }
            }
        }
        taskToCancel?.let(::cancelTask)
        taskToStart?.let { task ->
            searchExecutor.execute { search(task) }
        }
        if (words == null) return null
        return toSuggestions(words)
    }

    private fun search(task: SearchTask) {
        if (task.cancelled.get()) {
            clearTaskIfCurrent(task)
            return
        }
        val request = task.request
        val words: List<WordScore>? = try {
            val outcome = holder.runSearch(
                searchId = task.id,
                openModel = openModel,
                cancelled = task.cancelled::get,
                canRestart = { settingsProvider()?.mUseEnglishModel == true },
            ) { model ->
                if (task.cancelled.get()) return@runSearch null
                val searchStart = System.nanoTime()
                try {
                    val tokens = model.tokenize(request.context.trimEnd(' '))
                    val contextIds = if (tokens.size > MAX_CONTEXT_TOKENS) {
                        tokens.copyOfRange(tokens.size - MAX_CONTEXT_TOKENS, tokens.size)
                    } else {
                        tokens
                    }
                    val taps = request.taps.map { model.tap(it.x, it.y) }
                    model.nextWords(contextIds, taps)
                } finally {
                    val elapsedMs = (System.nanoTime() - searchStart) / 1_000_000
                    Log.i(TAG, "English model search took $elapsedMs ms")
                }
            }
            when (outcome) {
                is EnglishModelHolder.SearchOutcome.Done ->
                    outcome.value?.let { words ->
                        normalizeTypedWords(
                            words,
                            request.typedWord,
                            if (request.typedWord.isEmpty()) null else environmentProvider(),
                        )
                    }
                EnglishModelHolder.SearchOutcome.Cancelled,
                EnglishModelHolder.SearchOutcome.Unavailable -> {
                    clearTaskIfCurrent(task)
                    return
                }
            }
        } catch (error: Throwable) {
            logSuggestionFailure(error)
            clearTaskIfCurrent(task)
            return
        }
        if (words == null) {
            clearTaskIfCurrent(task)
            return
        }

        var notify = false
        synchronized(stateLock) {
            if (!closed && !task.cancelled.get() &&
                activeTask === task && activeRequest == request) {
                activeTask = null
                activeRequest = null
                completedRequest = request
                completedWords = words
                notify = words.isNotEmpty()
            }
        }
        if (notify) {
            environmentProvider()?.onEnglishModelWordsReady()
        }
    }

    private fun normalizeTypedWords(
        words: List<WordScore>,
        typedWord: String,
        environment: EnglishModelEnvironment?,
    ): List<WordScore> {
        if (typedWord.isEmpty()) return words
        val lowerInitialCaps = typedWord.none { it.isUpperCase() }
        val seen = HashSet<String>(words.size)
        val normalized = ArrayList<WordScore>(words.size)
        for (wordScore in words) {
            var word = wordScore.word
            if (lowerInitialCaps && hasOnlyInitialCapital(word)) {
                word = word.lowercase(Locale.ROOT)
            }
            if (word == typedWord) continue
            if (!seen.add(word)) continue
            if (!isKnownTypedWord(word, environment)) continue
            normalized.add(
                if (word == wordScore.word) wordScore else wordScore.copy(word = word)
            )
        }
        return normalized
    }

    private fun isKnownTypedWord(word: String, environment: EnglishModelEnvironment?): Boolean {
        if (environment == null) return false
        if (environment.isValidSuggestionWord(word)) return true
        return hasOnlyInitialCapital(word) &&
            environment.isValidSuggestionWord(word.lowercase(Locale.ROOT))
    }

    private fun hasOnlyInitialCapital(word: String): Boolean =
        word.isNotEmpty() && word[0].isUpperCase() &&
            word.substring(1).none { it.isUpperCase() }

    private fun cancelTask(task: SearchTask) {
        if (task.cancelled.compareAndSet(false, true)) {
            holder.cancelSearch(task.id)
        }
    }

    private fun clearTaskIfCurrent(task: SearchTask) {
        synchronized(stateLock) {
            if (activeTask === task) {
                activeTask = null
                activeRequest = null
            }
        }
    }

    private fun invalidateAll() {
        val task = synchronized(stateLock) {
            val previous = activeTask
            activeTask = null
            activeRequest = null
            completedRequest = null
            completedWords = emptyList()
            previous
        }
        task?.let(::cancelTask)
    }

    private fun toSuggestions(words: List<WordScore>): ArrayList<SuggestedWordInfo>? {
        if (words.isEmpty()) return null
        val suggestions = ArrayList<SuggestedWordInfo>(words.size)
        for (wordScore in words) {
            if (wordScore.word.isEmpty()) continue
            suggestions.add(
                SuggestedWordInfo(
                    wordScore.word,
                    "",
                    MODEL_SCORE_BASE - suggestions.size,
                    SuggestedWordInfo.KIND_PREDICTION,
                    this,
                    SuggestedWordInfo.NOT_AN_INDEX,
                    SuggestedWordInfo.NOT_A_CONFIDENCE,
                )
            )
        }
        return suggestions.ifEmpty { null }
    }

    private fun logSuggestionFailure(error: Throwable) {
        if (!suggestionFailureLogged) {
            suggestionFailureLogged = true
            Log.w(TAG, "The English model failed to suggest", error)
        }
    }

    override fun onFinishInput() {
        invalidateAll()
    }

    override fun close() {
        val task = synchronized(stateLock) {
            closed = true
            val previous = activeTask
            activeTask = null
            activeRequest = null
            completedRequest = null
            completedWords = emptyList()
            previous
        }
        task?.let(::cancelTask)
        if (released.compareAndSet(false, true)) {
            holder.releaseOwner()
        }
    }

    override fun isInDictionary(word: String?): Boolean = false

    private object SharedSearchExecutor : Executor {
        private val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "EnglishModelSearch").apply { isDaemon = true }
        }

        override fun execute(command: Runnable) {
            executor.execute(command)
        }
    }

    companion object {
        const val TAG = "ModelDictionary"
        const val MAX_CONTEXT_CHARS = 256
        const val MAX_CONTEXT_TOKENS = 32
        const val MAX_TAPS = EnglishTapMapper.MAX_TAPS
        private const val MODEL_SCORE_BASE = 199
        internal val sharedHolder = EnglishModelHolder()
        private val searchIds = AtomicLong(0)
        private val sharedSearchExecutor: Executor = SharedSearchExecutor
    }
}
