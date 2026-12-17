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
 * returns them as predictions once a background search finishes. With letters
 * typed it returns nothing for now. Until the merging ticket, model words get
 * scores just below the 200+ scores of user-history next-word predictions, so
 * user-history words stay ahead of them (while the main dictionary's next
 * words, below 190, stay behind).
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
    private var activeKey: String? = null
    private var completedKey: String? = null
    private var completedWords: List<WordScore> = emptyList()

    private class SearchTask(val id: Long, val key: String) {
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
        if (composedData == null || composedData.mTypedWord.isNotEmpty() || composedData.mIsBatchMode) {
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
        val context = environment.textBeforeCursor(MAX_CONTEXT_CHARS)
        if (context == null) {
            invalidateAll()
            return null
        }
        val key = context.toString()
        holder.start(openModel)

        var taskToCancel: SearchTask? = null
        var taskToStart: SearchTask? = null
        val words: List<WordScore>? = synchronized(stateLock) {
            if (closed) {
                null
            } else if (completedKey == key) {
                completedWords
            } else {
                completedKey = null
                completedWords = emptyList()
                val current = activeTask
                if (current != null && activeKey == key) {
                    null
                } else {
                    if (current != null) {
                        taskToCancel = current
                    }
                    val task = SearchTask(searchIds.incrementAndGet(), key)
                    activeTask = task
                    activeKey = key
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
        val key = task.key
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
                    val tokens = model.tokenize(key.trimEnd(' '))
                    val contextIds = if (tokens.size > MAX_CONTEXT_TOKENS) {
                        tokens.copyOfRange(tokens.size - MAX_CONTEXT_TOKENS, tokens.size)
                    } else {
                        tokens
                    }
                    model.nextWords(contextIds)
                } finally {
                    val elapsedMs = (System.nanoTime() - searchStart) / 1_000_000
                    Log.i(TAG, "English model search took $elapsedMs ms")
                }
            }
            when (outcome) {
                is EnglishModelHolder.SearchOutcome.Done -> outcome.value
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
                activeTask === task && activeKey == key) {
                activeTask = null
                activeKey = null
                completedKey = key
                completedWords = words
                notify = words.isNotEmpty()
            }
        }
        if (notify) {
            environmentProvider()?.onEnglishModelWordsReady()
        }
    }

    private fun cancelTask(task: SearchTask) {
        if (task.cancelled.compareAndSet(false, true)) {
            holder.cancelSearch(task.id)
        }
    }

    private fun clearTaskIfCurrent(task: SearchTask) {
        synchronized(stateLock) {
            if (activeTask === task) {
                activeTask = null
                activeKey = null
            }
        }
    }

    private fun invalidateAll() {
        val task = synchronized(stateLock) {
            val previous = activeTask
            activeTask = null
            activeKey = null
            completedKey = null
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
            activeKey = null
            completedKey = null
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
        private const val MODEL_SCORE_BASE = 199
        internal val sharedHolder = EnglishModelHolder()
        private val searchIds = AtomicLong(0)
        private val sharedSearchExecutor: Executor = SharedSearchExecutor
    }
}
