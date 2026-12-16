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
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The `model` dictionary: English next-word suggestions from the bundled
 * native model.
 *
 * With nothing typed it asks the model for the words after the text before
 * the cursor (trailing space dropped, at most [MAX_CONTEXT_TOKENS] tokens) and
 * returns them as predictions. With letters typed it returns nothing for now.
 * Until the merging ticket, model words get scores just below the 200+ scores
 * of user-history next-word predictions, so user-history words stay ahead of
 * them (while the main dictionary's next words, below 190, stay behind).
 *
 * Every other case falls back to no suggestions: setting off, model files
 * missing or failing their checksum or load, non-English locale, Zhuyin active,
 * password fields, and fields that turn off learning. Model load failure is
 * logged once without any typed text.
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
) : Dictionary(TYPE_MODEL, locale) {
    private val released = AtomicBoolean(false)
    @Volatile
    private var suggestionFailureLogged = false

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
            return null
        }
        if (mLocale?.language != "en") return null
        val settings = settingsProvider() ?: return null
        if (!settings.mUseEnglishModel) {
            holder.releaseEngine()
            return null
        }
        val inputAttributes = settings.mInputAttributes
        if (inputAttributes.mIsPasswordField || inputAttributes.mNoLearning) return null
        val environment = environmentProvider() ?: return null
        if (environment.isZhuyinActive()) return null
        val context = environment.textBeforeCursor(MAX_CONTEXT_CHARS) ?: return null
        holder.start(openModel)

        val words = try {
            holder.withEngine { model ->
                val tokens = model.tokenize(context.toString().trimEnd())
                val contextIds = if (tokens.size > MAX_CONTEXT_TOKENS) {
                    tokens.copyOfRange(tokens.size - MAX_CONTEXT_TOKENS, tokens.size)
                } else {
                    tokens
                }
                model.nextWords(contextIds)
            }
        } catch (error: Throwable) {
            logSuggestionFailure(error)
            return null
        } ?: return null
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

    override fun close() {
        if (released.compareAndSet(false, true)) {
            holder.releaseOwner()
        }
    }

    override fun isInDictionary(word: String?): Boolean = false

    companion object {
        const val TAG = "ModelDictionary"
        const val MAX_CONTEXT_CHARS = 256
        const val MAX_CONTEXT_TOKENS = 32
        private const val MODEL_SCORE_BASE = 199
        private val sharedHolder = EnglishModelHolder()
    }
}
