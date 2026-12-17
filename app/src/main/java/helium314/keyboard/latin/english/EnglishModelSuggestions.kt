// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.english

import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.suggestions.SuggestedWordInfo

/**
 * Orders suggestions when the English model has produced words.
 *
 * With a word being typed, a user-history or personal-dictionary word that
 * matches the typed word stays ahead of the model; the model's words follow
 * in model-score order, then the remaining suggestions in their existing
 * order. With nothing typed, the model's next words come first, followed by
 * the remaining suggestions except words the model already suggested.
 */
object EnglishModelSuggestions {
    @JvmStatic
    fun isModelSuggestion(info: SuggestedWordInfo): Boolean =
        info.sourceDict.mDictType == Dictionary.TYPE_MODEL

    @JvmStatic
    @JvmOverloads
    fun merge(
        suggestions: List<SuggestedWordInfo>,
        typedWord: String,
        preferred: SuggestedWordInfo? = null,
    ): List<SuggestedWordInfo> {
        if (suggestions.none(::isModelSuggestion)) return suggestions
        val model = ArrayList<SuggestedWordInfo>()
        val matchingChoices = ArrayList<SuggestedWordInfo>()
        val remaining = ArrayList<SuggestedWordInfo>()
        for (info in suggestions) {
            when {
                isModelSuggestion(info) -> model.add(info)
                typedWord.isNotEmpty() && isMatchingUserChoice(info, typedWord) ->
                    matchingChoices.add(info)
                else -> remaining.add(info)
            }
        }
        model.sortByDescending { it.score }
        val ordered = if (typedWord.isEmpty()) model + remaining else matchingChoices + model + remaining
        val seen = HashMap<String, Int>()
        val merged = ArrayList<SuggestedWordInfo>(ordered.size)
        for (info in ordered) {
            val key = info.word
            val existing = seen[key]
            if (existing == null) {
                seen[key] = merged.size
                merged.add(info)
            } else if (info === preferred) {
                // Keep HeliBoard's own autocorrection candidate object if the
                // model or another dictionary suggested the same word.
                merged[existing] = info
            }
        }
        return merged
    }

    @JvmStatic
    fun isMatchingUserChoice(info: SuggestedWordInfo, typedWord: String): Boolean {
        val type = info.sourceDict.mDictType
        if (type != Dictionary.TYPE_USER_HISTORY && type != Dictionary.TYPE_USER) return false
        return info.word.equals(typedWord, ignoreCase = true)
    }
}
