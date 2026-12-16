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
    private var owners = 0
    private var state = State.IDLE
    private var engine: EnglishModelEngine? = null
    private var activeSearches = 0
    private var closingSearches = false
    private var discardLoad = false

    private enum class State { IDLE, LOADING, READY, FAILED }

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
        if (shouldStart) {
            Thread({ load(openModel) }, "EnglishModelLoader").apply { isDaemon = true }.start()
        }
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
     * becomes true. Returns whether the engine is ready to use.
     */
    fun awaitReady(cancelled: () -> Boolean): Boolean {
        synchronized(lock) {
            while (true) {
                if (cancelled()) return false
                when (state) {
                    State.LOADING -> (lock as java.lang.Object).wait(50)
                    State.READY -> return true
                    State.IDLE, State.FAILED -> return false
                }
            }
        }
    }

    private fun notifyWaiters() {
        (lock as java.lang.Object).notifyAll()
    }

    /** Runs [block] on the ready engine, or returns null without waiting. */
    fun <T> withEngine(block: (EnglishModelEngine) -> T): T? {
        synchronized(engineLock) {
            val current = synchronized(lock) {
                if (state != State.READY || closingSearches) return null
                val loadedEngine = engine ?: return null
                activeSearches++
                loadedEngine
            }
            try {
                return block(current)
            } finally {
                val toClose = synchronized(lock) {
                    activeSearches--
                    if (activeSearches == 0 && closingSearches) {
                        closingSearches = false
                        engine = null
                        state = State.IDLE
                        current
                    } else {
                        null
                    }
                }
                if (toClose != null) closeQuietly(toClose)
            }
        }
    }

    private fun closeQuietly(model: EnglishModelEngine) {
        runCatching { model.close() }
    }
}
