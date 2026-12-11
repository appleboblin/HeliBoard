// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import io.github.appleboblin.zhuyin.InMemoryUserDictionaryStore
import io.github.appleboblin.zhuyin.UserDictionaryEntry
import io.github.appleboblin.zhuyin.UserDictionaryStore
import java.io.ByteArrayInputStream
import java.io.StringWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The Zhuyin word list as the settings screen changes it: search, add, delete,
 * import, export and clear learning, against the engine's in-memory store.
 */
class ZhuyinSettingsActionsTest {
    private var now = 0L
    private fun tick(): Long = ++now

    private val store = InMemoryUserDictionaryStore(::tick)
    private val actions = ZhuyinSettingsActions(
        store = store,
        scratchStore = { InMemoryUserDictionaryStore(::tick) },
        clock = ::tick
    )

    private fun import(text: String): ZhuyinImportOutcome =
        ByteArrayInputStream(text.toByteArray()).use { actions.import(it) }

    private fun words() = actions.entries().map { it.word }

    @Test
    fun theListIsNewestFirstAndSearchNarrowsByReadingOrWord() {
        actions.add("ㄋㄧˇ", "你")
        actions.add("ㄋㄧˇ", "妳")
        actions.add("ㄕˋ", "是")

        assertEquals(listOf("是", "妳", "你"), words())
        assertEquals(listOf("妳", "你"), actions.entries("ㄋ").map { it.word })
        assertEquals(listOf("是"), actions.entries("是").map { it.word })
    }

    @Test
    fun aSearchAtTheStoreLimitSaysItShowsOnlyTheFirstMatches() {
        val limit = UserDictionaryStore.DEFAULT_SEARCH_LIMIT
        repeat(limit - 1) { actions.add("ㄕˋ", "是$it") }
        assertFalse(actions.search("是").limitReached)

        actions.add("ㄕˋ", "是${limit - 1}")
        val atLimit = actions.search("是")
        assertEquals(limit, atLimit.entries.size)
        assertTrue(atLimit.limitReached)

        actions.add("ㄕˋ", "是$limit")
        val overLimit = actions.search("是")
        assertEquals(limit, overLimit.entries.size)
        assertTrue(overLimit.limitReached)
    }

    @Test
    fun theWholeWordListIsNotCutByTheStoreSearchLimit() {
        val limit = UserDictionaryStore.DEFAULT_SEARCH_LIMIT
        repeat(limit + 1) { actions.add("ㄕˋ", "是$it") }

        val all = actions.search("")
        assertEquals(limit + 1, all.entries.size)
        assertFalse(all.limitReached)
    }

    @Test
    fun addingUsesTheEngineRulesAndTheKeyboardSeesTheWord() {
        actions.add("ㄋㄧˇ", "你")

        assertEquals(listOf("你"), store.getCandidates("ㄋㄧˇ"))
        assertEquals(1, actions.entries().size)
    }

    @Test
    fun addingRejectsWhatTheEngineWouldNotImport() {
        assertFailsWith<IllegalArgumentException> { actions.add("", "你") }
        assertFailsWith<IllegalArgumentException> { actions.add(" ", "你") }
        assertFailsWith<IllegalArgumentException> { actions.add("ㄋㄧˇ", "") }
        assertFailsWith<IllegalArgumentException> { actions.add("ㄋ".repeat(257), "你") }
        assertFailsWith<IllegalArgumentException> { actions.add("ㄋㄧˇ", "你".repeat(257)) }

        assertEquals(emptyList(), actions.entries())
    }

    @Test
    fun deletingRemovesTheEntry() {
        actions.add("ㄋㄧˇ", "你")
        actions.add("ㄕˋ", "是")
        val selected = actions.entries().first { it.word == "你" }

        assertTrue(actions.delete(selected))
        assertEquals(listOf("是"), words())
    }

    @Test
    fun importAddsNewWordsAndSkipsOnesYouAlreadyHave() {
        actions.add("ㄋㄧˇ", "你")

        val outcome = import(
            """
            {"version":2,"entries":[
              {"zhuyin":"ㄋㄧˇ","word":"你"},
              {"zhuyin":"ㄕˋ","word":"是"}
            ]}
            """.trimIndent()
        )

        assertEquals(ZhuyinImportOutcome(added = 1, skipped = 1), outcome)
        assertEquals(setOf("你", "是"), words().toSet())
    }

    @Test
    fun importSkipsDuplicatesWithinTheFile() {
        val outcome = import(
            """
            {"entries":[
              {"zhuyin":"ㄋㄧˇ","word":"你"},
              {"zhuyin":"ㄋㄧˇ","word":"你"},
              {"zhuyin":"ㄕˋ","word":"是"}
            ]}
            """.trimIndent()
        )

        assertEquals(ZhuyinImportOutcome(added = 2, skipped = 1), outcome)
        assertEquals(setOf("你", "是"), words().toSet())
    }

    @Test
    fun importReadsDynamicTextLinesAndASecondImportSkipsEverything() {
        val first = import("ㄋㄧˇ\t你\n# a comment\nㄕˋ,是\n\n")
        assertEquals(ZhuyinImportOutcome(added = 2, skipped = 0), first)

        val second = import("ㄋㄧˇ\t你\nㄕˋ,是\n")
        assertEquals(ZhuyinImportOutcome(added = 0, skipped = 2), second)
        assertEquals(setOf("你", "是"), words().toSet())
    }

    @Test
    fun importDoesNotTakeLearnedPicksFromTheFile() {
        import(
            """
            {"version":2,"entries":[],"learning":[
              {"reading":"ㄋㄧˇ","word":"妳","count":5}
            ]}
            """.trimIndent()
        )

        assertEquals(0, store.learningEntryCount())
    }

    @Test
    fun exportWritesTheWordListWithoutLearnedPicks() {
        actions.add("ㄋㄧˇ", "你")
        store.recordSelection("ㄋㄧˇ", "妳")

        val writer = StringWriter()
        assertEquals(1, actions.export(writer))
        val text = writer.toString()

        assertTrue(text.contains("\"zhuyin\": \"ㄋㄧˇ\""), text)
        assertTrue(text.contains("\"word\": \"你\""), text)
        assertFalse(text.contains("\"learning\""), text)
        assertFalse(text.contains("妳"), text)
    }

    @Test
    fun anExportCanBeImportedAgainIntoAnEmptyList() {
        actions.add("ㄋㄧˇ", "你")
        actions.add("ㄕˋ", "是")
        val writer = StringWriter()
        actions.export(writer)

        val otherStore = InMemoryUserDictionaryStore()
        val otherActions = ZhuyinSettingsActions(otherStore, { InMemoryUserDictionaryStore() })
        val outcome = ByteArrayInputStream(writer.toString().toByteArray())
            .use { otherActions.import(it) }

        assertEquals(ZhuyinImportOutcome(added = 2, skipped = 0), outcome)
        assertEquals(setOf("你", "是"), otherActions.entries().map { it.word }.toSet())
    }

    @Test
    fun clearLearningRemovesPicksAndNextWordsButKeepsTheWordList() {
        actions.add("ㄋㄧˇ", "你")
        store.recordSelection("ㄋㄧˇ", "妳")

        assertEquals(1, actions.clearLearning())

        assertEquals(0, store.learningEntryCount())
        assertEquals(listOf("你"), words())
    }

    @Test
    fun deleteNeedsTheEntryItShows() {
        actions.add("ㄋㄧˇ", "你")
        val shown: UserDictionaryEntry = actions.entries().single()
        store.updateEntry(shown.id, shown.zhuyin, "妳")

        assertFalse(actions.delete(shown))
        assertEquals(listOf("妳"), words())
    }
}
