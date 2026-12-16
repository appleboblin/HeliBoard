// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.english

import helium314.keyboard.model.EnglishModel
import helium314.keyboard.model.WordScore

/** The model operations the dictionary needs; tests substitute a fake. */
interface EnglishModelEngine : AutoCloseable {
    /** Token ids for [text], without BOS or EOS. */
    fun tokenize(text: String): IntArray

    /** The most likely whole words after the context tokens, best first. */
    fun nextWords(contextIds: IntArray): List<WordScore>

    /** Asks a [nextWords] call running on another thread to stop. */
    fun cancelSearch() {}

    override fun close()
}

internal class NativeEnglishModelEngine(private val model: EnglishModel) : EnglishModelEngine {
    override fun tokenize(text: String): IntArray = model.tokenize(text)

    override fun nextWords(contextIds: IntArray): List<WordScore> =
        model.words(model.prompt(contextIds))

    override fun cancelSearch() = model.cancelSearch()

    override fun close() = model.close()
}
