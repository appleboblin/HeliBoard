// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.english

import helium314.keyboard.latin.utils.Log

/**
 * The one English model of the process.
 *
 * Dictionaries retain it while they exist and release their owner on close;
 * the engine loads once on a background thread and is shared by all English
 * groups. A search never waits for the load, and releasing never waits for a
 * running load or search. The engine is freed on the worker once the last
 * running search ends.
 */
internal class EnglishModelHolder {
    private val lock = Any()
    private val engineLock = Any()
    // Guards the engine lifetime against cancelSearch and close. It is never
    // held while a native search runs, so cancelling from the main thread does
    // not wait on the model.
    private val cancelLock = Any()
    private var owners = 0
    private var state = State.IDLE
    private var engine: EnglishModelEngine? = null
    private var activeSearches = 0
    private var closingSearches = false
    private var discardLoad = false
    private var activeSearchId = 0L

    private enum class State { IDLE, LOADING, READY, FAILED }

    internal sealed class SearchOutcome<out T> {
        data class Done<T>(val value: T) : SearchOutcome<T>()
        object Cancelled : SearchOutcome<Nothing>()
        object Unavailable : SearchOutcome<Nothing>()
    }

    private sealed class EngineAttempt<out T> {
        data class Done<T>(val value: T) : EngineAttempt<T>()
        object Retry : EngineAttempt<Nothing>()
    }

    fun retain() {
        synchronized(lock) { owners++ }
    }

    fun releaseOwner() {
        val release = synchronized(lock) {
            if (owners > 0) owners--
            owners == 0
        }
        if (release) releaseEngine()
    }

    /** Starts the one background load if an owner exists and none is trying. */
    fun start(openModel: () -> EnglishModelEngine) {
        val shouldStart = synchronized(lock) {
            when {
                owners == 0 -> false
                state == State.IDLE -> {
                    state = State.LOADING
                    discardLoad = false
                    notifyWaiters()
                    true
                }
                state == State.LOADING -> {
                    discardLoad = false
                    false
                }
                else -> false
            }
        }
        if (shouldStart) spawnLoad(openModel)
    }

    private fun spawnLoad(openModel: () -> EnglishModelEngine) {
        Thread({ load(openModel) }, "EnglishModelLoader").apply { isDaemon = true }.start()
    }

    private fun load(openModel: () -> EnglishModelEngine) {
        val loaded = try {
            Result.success(openModel())
        } catch (error: Throwable) {
            Result.failure(error)
        }
        var toClose: EnglishModelEngine? = null
        var failure: Throwable? = null
        synchronized(lock) {
            if (discardLoad || owners == 0) {
                discardLoad = false
                state = State.IDLE
                toClose = loaded.getOrNull()
            } else {
                loaded.fold(
                    onSuccess = { loadedEngine ->
                        engine = loadedEngine
                        state = State.READY
                    },
                    onFailure = { error ->
                        state = State.FAILED
                        failure = error
                    },
                )
            }
            notifyWaiters()
        }
        toClose?.let { closeQuietly(it) }
        failure?.let { Log.w(ModelDictionary.TAG, "Cannot load the English model", it) }
    }

    /** Releases the engine without waiting for a running load or search. */
    fun releaseEngine() {
        var toClose: EnglishModelEngine? = null
        synchronized(lock) {
            when (state) {
                State.IDLE -> {}
                State.LOADING -> discardLoad = true
                State.READY -> {
                    if (activeSearches > 0) {
                        closingSearches = true
                    } else {
                        toClose = engine
                        engine = null
                        state = State.IDLE
                    }
                }
                State.FAILED -> state = State.IDLE
            }
            notifyWaiters()
        }
        toClose?.let { closeQuietly(it) }
    }

    /**
     * Waits on a worker thread until a load finishes, or until [cancelled]
     * becomes true, then runs [block] on the ready engine. When the engine was
     * released while this search was queued, starts the load again if an owner
     * remains and [canRestart] allows it. Returns without waiting when no
     * engine can be used.
     */
    fun <T> runSearch(
        searchId: Long,
        openModel: () -> EnglishModelEngine,
        cancelled: () -> Boolean,
        canRestart: () -> Boolean,
        block: (EnglishModelEngine) -> T,
    ): SearchOutcome<T> {
        while (true) {
            if (cancelled()) return SearchOutcome.Cancelled
            var startLoad = false
            var ready = false
            var waitForChange = false
            synchronized(lock) {
                when (state) {
                    State.LOADING -> waitForChange = true
                    State.READY -> {
                        if (closingSearches) waitForChange = true else ready = true
                    }
                    State.IDLE -> {
                        if (owners == 0 || !canRestart()) return SearchOutcome.Unavailable
                        state = State.LOADING
                        discardLoad = false
                        notifyWaiters()
                        startLoad = true
                        waitForChange = true
                    }
                    State.FAILED -> return SearchOutcome.Unavailable
                }
            }
            if (startLoad) spawnLoad(openModel)
            if (ready) {
                when (val attempt = runEngine(searchId, block)) {
                    is EngineAttempt.Done -> return SearchOutcome.Done(attempt.value)
                    EngineAttempt.Retry -> continue
                }
            }
            if (waitForChange) {
                synchronized(lock) {
                    if (cancelled()) return SearchOutcome.Cancelled
                    val stillWaiting =
                        state == State.LOADING || (state == State.READY && closingSearches)
                    if (stillWaiting) {
                        (lock as java.lang.Object).wait(50)
                    }
                }
            }
        }
    }

    private fun <T> runEngine(searchId: Long, block: (EnglishModelEngine) -> T): EngineAttempt<T> {
        synchronized(engineLock) {
            val current = synchronized(lock) {
                if (state != State.READY || closingSearches) return EngineAttempt.Retry
                val loadedEngine = engine ?: return EngineAttempt.Retry
                activeSearches++
                loadedEngine
            }
            synchronized(cancelLock) { activeSearchId = searchId }
            var attempt: EngineAttempt<T> = EngineAttempt.Retry
            try {
                attempt = EngineAttempt.Done(block(current))
            } finally {
                val toClose = synchronized(lock) {
                    activeSearches--
                    if (activeSearches == 0 && closingSearches) {
                        closingSearches = false
                        engine = null
                        state = State.IDLE
                        notifyWaiters()
                        current
                    } else {
                        null
                    }
                }
                synchronized(cancelLock) {
                    if (activeSearchId == searchId) activeSearchId = 0
                    if (toClose != null) runCatching { toClose.close() }
                }
            }
            return attempt
        }
    }

    /**
     * Cancels the running search only if it has [searchId]. The engine cannot
     * be closed while the cancel call is in progress.
     */
    fun cancelSearch(searchId: Long) {
        if (searchId <= 0L) return
        synchronized(cancelLock) {
            if (activeSearchId != searchId) return
            val current = synchronized(lock) { engine } ?: return
            runCatching { current.cancelSearch() }
        }
    }

    private fun notifyWaiters() {
        (lock as java.lang.Object).notifyAll()
    }

    /** Runs [block] on the ready engine, or returns null without waiting. */
    fun <T> withEngine(block: (EnglishModelEngine) -> T): T? {
        return when (val attempt = runEngine(0L, block)) {
            is EngineAttempt.Done -> attempt.value
            EngineAttempt.Retry -> null
        }
    }

    private fun closeQuietly(model: EnglishModelEngine) {
        synchronized(cancelLock) {
            runCatching { model.close() }
        }
    }
}
