// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.english

import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import java.util.Locale

/**
 * Orders suggestions when the English model has produced words.
 *
 * The caller keeps the typed word and HeliBoard's own first choice (the
 * autocorrection when there is one) before the merged part. After them,
 * matching user-history or personal-dictionary words stay ahead of the model,
 * the model's words follow in model-score order, then the remaining
 * suggestions in their existing order. With nothing typed, the model's next
 * words come first, followed by the remaining suggestions. Duplicates are
 * compared case-insensitively against the words already in the list.
 */
object EnglishModelSuggestions {
    @JvmStatic
    fun isModelSuggestion(info: SuggestedWordInfo): Boolean =
        info.sourceDict.mDictType == Dictionary.TYPE_MODEL

    @JvmStatic
    @JvmOverloads
    fun merge(
        suggestions: List<SuggestedWordInfo>,
        modelSuggestions: List<SuggestedWordInfo>,
        typedWord: String,
        fixedWords: Collection<String> = emptyList(),
    ): List<SuggestedWordInfo> {
        if (modelSuggestions.isEmpty()) return suggestions
        val model = ArrayList(modelSuggestions)
        model.sortByDescending { it.score }
        val matchingChoices = ArrayList<SuggestedWordInfo>()
        val remaining = ArrayList<SuggestedWordInfo>()
        for (info in suggestions) {
            when {
                typedWord.isNotEmpty() && isMatchingUserChoice(info, typedWord) ->
                    matchingChoices.add(info)
                else -> remaining.add(info)
            }
        }
        val ordered = if (typedWord.isEmpty()) model + remaining else matchingChoices + model + remaining
        val seen = HashSet<String>()
        fixedWords.forEach { seen.add(it.lowercase(Locale.ROOT)) }
        val merged = ArrayList<SuggestedWordInfo>(ordered.size)
        for (info in ordered) {
            val key = info.word.lowercase(Locale.ROOT)
            if (seen.add(key)) {
                merged.add(info)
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
