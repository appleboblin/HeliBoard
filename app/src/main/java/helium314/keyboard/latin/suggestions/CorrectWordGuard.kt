// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.suggestions

import java.text.Normalizer
import java.util.Locale

/** Keeps autocorrect from replacing a word that is already spelled correctly. */
object CorrectWordGuard {
    private val notLetters = Regex("[^\\p{L}]")

    /**
     * Whether [typedWord] must stay as typed instead of becoming [correction].
     *
     * A correctly spelled word is only replaced when the dictionary asks for it (a
     * whitelisted correction such as "im" -> "I'm"), or by a form with the same letters
     * and different accents or apostrophes ("ne" -> "né", "its" -> "it's"), which the
     * context decides. Previous words are not enough evidence for a different word
     * ("in" -> "I'm") or for a capital letter ("more" -> "More").
     *
     * [typedWordInfo] is the typed word's own suggestion, if it has one. When it's from
     * another language than the correction, the caller's language check decides.
     */
    fun keepsTypedWord(
        typedWord: String,
        correction: SuggestedWordInfo,
        typedWordInfo: SuggestedWordInfo?,
        isCorrectlySpelled: (String) -> Boolean,
    ): Boolean {
        if (typedWord.isEmpty() || correction.isKindOf(SuggestedWordInfo.KIND_WHITELIST)) return false
        if (typedWordInfo != null && typedWordInfo.sourceDict.mLocale != correction.sourceDict.mLocale) return false
        val differsOnlyInCase = typedWord.equals(correction.word, ignoreCase = true)
        if (!differsOnlyInCase && letters(typedWord) == letters(correction.word)) return false
        // a capital from Shift or the start of a sentence isn't in the dictionary's form
        return isCorrectlySpelled(typedWord) || isCorrectlySpelled(typedWord.lowercase(Locale.ROOT))
    }

    // decomposing splits accents off their letters, so they are dropped with the apostrophes
    private fun letters(word: String): String =
        Normalizer.normalize(word, Normalizer.Form.NFD).replace(notLetters, "").lowercase(Locale.ROOT)
}
