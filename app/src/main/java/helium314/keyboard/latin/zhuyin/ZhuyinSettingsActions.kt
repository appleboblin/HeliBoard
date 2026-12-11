// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import io.github.appleboblin.zhuyin.InMemoryUserDictionaryStore
import io.github.appleboblin.zhuyin.UserDictionaryEntry
import io.github.appleboblin.zhuyin.UserDictionaryStore
import io.github.appleboblin.zhuyin.UserDictionaryTransfer
import java.io.InputStream
import java.io.Writer

/** How many words an import added and how many it left out as duplicates. */
data class ZhuyinImportOutcome(
    val added: Int,
    val skipped: Int
)

/** The words matching a search, and whether the store's limit cut the list. */
data class ZhuyinSearchResult(
    val entries: List<UserDictionaryEntry>,
    val limitReached: Boolean
)

/**
 * What the Zhuyin settings screen does to the word list.
 *
 * The screen only draws the list and asks here; the store is the engine's
 * [UserDictionaryStore]. Importing parses the file into a scratch store with
 * [UserDictionaryTransfer], keeps the words the list does not have yet, and
 * counts the rest as skipped, so a file can be imported twice without
 * replacing or duplicating anything.
 */
class ZhuyinSettingsActions(
    private val store: UserDictionaryStore,
    private val scratchStore: () -> UserDictionaryStore = { InMemoryUserDictionaryStore() },
    private val clock: () -> Long = System::currentTimeMillis
) {
    /** The words matching [query] by reading or word, newest first. */
    fun entries(query: String = ""): List<UserDictionaryEntry> = search(query).entries

    /**
     * The words matching [query] by reading or word, newest first, and whether
     * the store's search limit cut the list. With no query it returns the
     * whole list, so the screen does not stop at the store's search limit.
     */
    fun search(query: String): ZhuyinSearchResult {
        if (query.isBlank()) return ZhuyinSearchResult(store.allEntries(), limitReached = false)
        val entries = store.search(query)
        return ZhuyinSearchResult(
            entries = entries,
            limitReached = entries.size == UserDictionaryStore.DEFAULT_SEARCH_LIMIT
        )
    }

    /**
     * Adds a word with its reading, validated by the engine's import rules.
     * @throws IllegalArgumentException when the reading or word is empty or too long.
     */
    fun add(reading: String, word: String) {
        store.addEntry(reading, word)
    }

    /** Removes [entry], returning false if it was changed or already gone. */
    fun delete(entry: UserDictionaryEntry): Boolean =
        store.deleteEntry(entry)

    /**
     * Adds the word list in Dynamic's JSON or text format, skipping words that
     * are already in the list or appear twice in the file. Learned picks in the
     * file are not imported.
     */
    fun import(input: InputStream): ZhuyinImportOutcome {
        scratchStore().use { scratch ->
            val parsed = UserDictionaryTransfer.import(scratch, input, clock)
            val known = store.allEntries().mapTo(mutableSetOf()) { it.zhuyin to it.word }
            val fresh = scratch.allEntries().filter { known.add(it.zhuyin to it.word) }
            store.applyImport(fresh, emptyList())
            return ZhuyinImportOutcome(added = fresh.size, skipped = parsed.entries - fresh.size)
        }
    }

    /**
     * Writes the word list in Dynamic's JSON format, without learned picks.
     * @return how many words were written.
     */
    fun export(writer: Writer): Int {
        UserDictionaryTransfer.export(store, writer, includeLearning = false)
        return store.entryCount("")
    }

    /**
     * Clears the learned picks and next-word pairs, keeping the word list.
     * @return how many learned rows were removed.
     */
    fun clearLearning(): Int =
        store.clearLearning()
}
