// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.ShadowBinaryDictionaryUtils
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.internal.KeyboardParams
import helium314.keyboard.latin.common.ComposedData
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.InputPointers
import helium314.keyboard.latin.common.StringUtils
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.dictionary.DictionaryStats
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValuesForSuggestion
import helium314.keyboard.latin.suggestions.Suggest
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import helium314.keyboard.latin.suggestions.SuggestedWords
import helium314.keyboard.latin.suggestions.SuggestionResults
import helium314.keyboard.latin.utils.prefs
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowLocaleManagerCompat::class,
    ShadowInputMethodManager2::class,
    ShadowBinaryDictionaryUtils::class,
])
class EnglishModelMergeTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private lateinit var facilitator: FakeFacilitator
    private lateinit var suggest: Suggest

    private class FakeDictionary(
        private val type: String,
    ) : Dictionary(type, Locale.ENGLISH) {
        override fun getSuggestions(
            composedData: ComposedData?,
            ngramContext: NgramContext?,
            proximityInfoHandle: Long,
            settingsValuesForSuggestion: SettingsValuesForSuggestion?,
            sessionId: Int,
            weightForLocale: Float,
            inOutWeightOfLangModelVsSpatialModel: FloatArray?,
        ): ArrayList<SuggestedWordInfo>? = null

        override fun isInDictionary(word: String?): Boolean = false
    }

    private class FakeFacilitator : DictionaryFacilitator {
        var typedResults: SuggestionResults =
            SuggestionResults(18, NgramContext.EMPTY_PREV_WORDS_INFO, false)
        var nextResults: SuggestionResults =
            SuggestionResults(18, NgramContext.EMPTY_PREV_WORDS_INFO, false)

        override fun isForLocale(locale: Locale?): Boolean = true
        override fun onStartInput() {}
        override fun onFinishInput() {}
        override fun isActive(): Boolean = true
        override fun getMainLocale(): Locale = Locale.ENGLISH
        override fun getCurrentLocale(): Locale = Locale.ENGLISH
        override fun usesSameSettings(
            locales: MutableList<Locale>,
            contacts: Boolean,
            apps: Boolean,
            personalization: Boolean,
        ): Boolean = true

        override fun resetDictionaries(
            context: Context,
            newLocale: Locale,
            useContactsDict: Boolean,
            useAppsDict: Boolean,
            usePersonalizedDicts: Boolean,
            forceReloadMainDictionary: Boolean,
            dictNamePrefix: String,
            listener: DictionaryFacilitator.DictionaryInitializationListener?,
        ) {}

        override fun removeWord(word: String) {}
        override fun closeDictionaries() {}
        override fun hasAtLeastOneInitializedMainDictionary(): Boolean = true
        override fun hasAtLeastOneUninitializedMainDictionary(): Boolean = false
        override fun waitForLoadingMainDictionaries(timeout: Long, unit: TimeUnit) {}
        override fun addToUserHistory(
            suggestion: String,
            wasAutoCapitalized: Boolean,
            ngramContext: NgramContext,
            timeStampInSeconds: Long,
            blockPotentiallyOffensive: Boolean,
        ) {}

        override fun adjustConfidences(word: String, wasAutoCapitalized: Boolean) {}
        override fun localesAndConfidences(): String? = null
        override fun unlearnFromUserHistory(
            word: String,
            ngramContext: NgramContext,
            timeStampInSeconds: Long,
            event: DictionaryFacilitator.UnlearnEvent,
        ) {}

        override fun getSuggestionResults(
            composedData: ComposedData,
            ngramContext: NgramContext,
            keyboard: Keyboard,
            settingsValuesForSuggestion: SettingsValuesForSuggestion,
            sessionId: Int,
            inputStyle: InputStyle,
        ): SuggestionResults =
            if (composedData.mTypedWord.isEmpty()) nextResults else typedResults

        override fun isValidSpellingWord(word: String): Boolean = true
        override fun isValidSuggestionWord(word: String): Boolean = true
        override fun clearUserHistoryDictionary(context: Context) {}
        override fun getDictionaryStats(context: Context): List<DictionaryStats> = emptyList()
    }

    @Before fun setUp() {
        latinIME.prefs().edit { clear() }
        val editorInfo = EditorInfo().apply { inputType = android.text.InputType.TYPE_CLASS_TEXT }
        Settings.getInstance().loadSettings(
            latinIME,
            Locale.ENGLISH,
            InputAttributes(editorInfo, false, latinIME.packageName),
        )
        facilitator = FakeFacilitator()
        suggest = Suggest(facilitator)
        suggest.setAutoCorrectionThreshold(Settings.getValues().mAutoCorrectionThreshold)
    }

    @After fun tearDown() {
        latinIME.prefs().edit { clear() }
    }

    private fun suggestion(
        word: String,
        score: Int,
        dictType: String = Dictionary.TYPE_MAIN,
        kindFlags: Int = SuggestedWordInfo.KIND_FLAG_APPROPRIATE_FOR_AUTO_CORRECTION,
    ) = SuggestedWordInfo(
        word,
        "",
        score,
        kindFlags,
        FakeDictionary(dictType),
        SuggestedWordInfo.NOT_AN_INDEX,
        SuggestedWordInfo.NOT_A_CONFIDENCE,
    )

    private fun modelSuggestion(word: String, score: Int) =
        suggestion(word, score, Dictionary.TYPE_MODEL, SuggestedWordInfo.KIND_PREDICTION)

    private fun results(vararg suggestions: SuggestedWordInfo) =
        SuggestionResults(18, NgramContext.EMPTY_PREV_WORDS_INFO, false).apply { addAll(suggestions) }

    private fun enableAutocorrect(threshold: Float) {
        latinIME.prefs().edit {
            putBoolean(Settings.PREF_AUTO_CORRECTION, true)
            putFloat(Settings.PREF_AUTO_CORRECT_CONFIDENCE, threshold)
            putBoolean(Settings.PREF_MORE_AUTO_CORRECTION, true)
        }
        val editorInfo = EditorInfo().apply { inputType = android.text.InputType.TYPE_CLASS_TEXT }
        Settings.getInstance().loadSettings(
            latinIME,
            Locale.ENGLISH,
            InputAttributes(editorInfo, false, latinIME.packageName),
        )
        suggest.setAutoCorrectionThreshold(Settings.getValues().mAutoCorrectionThreshold)
    }

    private fun getSuggestedWords(typedWord: String): SuggestedWords {
        val wc = WordComposer()
        if (typedWord.isNotEmpty()) {
            StringUtils.toCodePointArray(typedWord).forEach {
                val e = Event.createEventForCodePointFromAlreadyTypedText(
                    it, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE
                )
                wc.applyProcessedEvent(wc.processEvent(e))
            }
        }
        wc.adviseCapitalizedModeBeforeFetchingSuggestions(CapsMode.OFF)
        val params = KeyboardParams()
        params.GRID_HEIGHT = 1
        params.GRID_WIDTH = 1
        params.mId = KeyboardLayoutSet.getFakeKeyboardId(KeyboardElement.ALPHABET)
        suggest.clearNextWordSuggestionsCache()
        return suggest.getSuggestedWords(
            wc,
            null,
            NgramContext.EMPTY_PREV_WORDS_INFO,
            Keyboard(params),
            Settings.getValues().mSettingsValuesForSuggestion,
            Settings.getValues().mAutoCorrectEnabled,
            InputStyle.NONE,
            0,
        )
    }

    @Test fun matchingHistoryAndPersonalWordsStayFirstAndNonMatchingGiveWayToModel() {
        facilitator.typedResults = results(
            suggestion("stroke", 650000, Dictionary.TYPE_MAIN),
            suggestion("strew", 500000, Dictionary.TYPE_USER_HISTORY),
            suggestion("Stroe", 1000, Dictionary.TYPE_USER_HISTORY),
            suggestion("STROE", 900, Dictionary.TYPE_USER),
            modelSuggestion("store", 199),
            modelSuggestion("stork", 198),
        )

        val result = getSuggestedWords("stroe")
        val visible = result.suggestedWordInfoList.drop(1).map { it.word }
        assertEquals(listOf("Stroe", "STROE", "store", "stork"), visible.take(4), visible.toString())
        assertTrue(
            visible.indexOf("stroke") > visible.indexOf("store"),
            "the main-dictionary word should come after the model: $visible",
        )
        assertTrue(
            visible.indexOf("strew") > visible.indexOf("store"),
            "the non-matching history word should come after the model: $visible",
        )
    }

    @Test fun exactHistoryMatchStaysFirstAheadOfModel() {
        facilitator.typedResults = results(
            suggestion("stroke", 650000, Dictionary.TYPE_MAIN),
            suggestion("stroe", 1000, Dictionary.TYPE_USER_HISTORY),
            modelSuggestion("store", 199),
        )

        val result = getSuggestedWords("stroe")
        val visible = result.suggestedWordInfoList.drop(1).map { it.word }
        assertEquals(listOf("stroe", "store"), visible.take(2), visible.toString())
        assertEquals(Dictionary.TYPE_USER_HISTORY, result.getInfo(1).sourceDict.mDictType)
    }

    @Test fun modelWordIsNotTheAutocorrectCandidateAndSpaceStillCommitsHeliBoardsChoice() {
        enableAutocorrect(0.24f)
        facilitator.typedResults = results(
            suggestion("stroke", 650000, Dictionary.TYPE_MAIN),
            modelSuggestion("store", 199),
        )

        val result = getSuggestedWords("stroe")
        assertEquals("store", result.suggestedWordInfoList.drop(1).first().word)
        assertTrue(result.willAutoCorrect, result.toString())
        assertEquals(
            SuggestedWordInfo.KIND_PREDICTION,
            result.getInfo(1).kind,
            "the first visible word should be the model prediction",
        )

        latinIME.mInputLogic.setSuggestedWords(result)
        val composerField = latinIME.mInputLogic.javaClass.getDeclaredField("mWordComposer")
            .apply { isAccessible = true }
        val composer = composerField.get(latinIME.mInputLogic) as WordComposer
        assertEquals(
            "stroke",
            composer.getAutoCorrectionOrNull()?.word,
            "space would not commit HeliBoard's own autocorrection",
        )
    }

    @Test fun duplicateModelWordKeepsHeliBoardsAutocorrectionCandidate() {
        enableAutocorrect(0.24f)
        facilitator.typedResults = results(
            suggestion("the", 650000, Dictionary.TYPE_MAIN),
            modelSuggestion("the", 199),
        )

        val result = getSuggestedWords("teh")
        val theEntries = result.suggestedWordInfoList.filter { it.word == "the" }
        assertEquals(1, theEntries.size, result.suggestedWordInfoList.map { it.word }.toString())
        assertEquals(Dictionary.TYPE_MAIN, theEntries.single().sourceDict.mDictType)
        latinIME.mInputLogic.setSuggestedWords(result)
        val composerField = latinIME.mInputLogic.javaClass.getDeclaredField("mWordComposer")
            .apply { isAccessible = true }
        val composer = composerField.get(latinIME.mInputLogic) as WordComposer
        val autoCorrection = composer.getAutoCorrectionOrNull()
        assertEquals("the", autoCorrection?.word)
        assertEquals(Dictionary.TYPE_MAIN, autoCorrection?.sourceDict?.mDictType)
    }

    @Test fun nextWordOrderPutsModelFirstThenHistoryWordsItDidNotSuggest() {
        facilitator.nextResults = results(
            modelSuggestion("next", 199),
            modelSuggestion("end", 198),
            suggestion("next", 250, Dictionary.TYPE_USER_HISTORY),
            suggestion("first", 240, Dictionary.TYPE_USER_HISTORY),
            suggestion("same", 184, Dictionary.TYPE_MAIN),
        )

        val result = getSuggestedWords("")
        assertEquals(
            listOf("next", "end", "first", "same"),
            result.suggestedWordInfoList.map { it.word },
        )
        assertEquals(Dictionary.TYPE_MODEL, result.getInfo(0).sourceDict.mDictType)
    }
}
