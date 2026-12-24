// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import android.os.Looper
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
import helium314.keyboard.latin.english.EnglishModelEnvironment
import helium314.keyboard.latin.english.EnglishModelSuggestions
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

        override fun isValidSpellingWord(word: String): Boolean = false // the tests type misspelled words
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

    @Test fun matchingHistoryStaysAheadOfModelAndNonMatchingGivesWay() {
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
        assertEquals("stroke", visible.first(), "HeliBoard's first suggestion stays first: $visible")
        assertTrue(
            visible.indexOf("Stroe") < visible.indexOf("store"),
            "the matching history word should come before the model: $visible",
        )
        assertTrue(
            visible.indexOf("strew") > visible.indexOf("store"),
            "the non-matching history word should come after the model: $visible",
        )
    }

    @Test fun exactHistoryMatchStaysFirstAheadOfModel() {
        facilitator.typedResults = results(
            suggestion("stroke", 650000, Dictionary.TYPE_MAIN),
            suggestion("stroe", 650000, Dictionary.TYPE_MAIN),
            suggestion("stroe", 1000, Dictionary.TYPE_USER_HISTORY),
            modelSuggestion("store", 199),
        )

        val result = getSuggestedWords("stroe")
        val visible = result.suggestedWordInfoList.drop(1).map { it.word }
        assertEquals(listOf("stroe", "store"), visible.take(2), visible.toString())
        assertEquals(Dictionary.TYPE_USER_HISTORY, result.getInfo(1).sourceDict.mDictType)
    }

    @Test fun heliBoardsFirstChoiceStaysAtIndexOneAndStripCentreCommitsIt() {
        enableAutocorrect(0.24f)
        facilitator.typedResults = results(
            suggestion("stroke", 650000, Dictionary.TYPE_MAIN),
            modelSuggestion("store", 199),
            modelSuggestion("stork", 198),
            modelSuggestion("strong", 197),
        )

        val result = getSuggestedWords("stroe")
        assertTrue(result.willAutoCorrect, result.toString())
        assertEquals("stroke", result.getWord(SuggestedWords.INDEX_OF_AUTO_CORRECTION))
        assertFalse(EnglishModelSuggestions.isModelSuggestion(result.getInfo(1)))
        assertEquals(
            listOf("store", "stork", "strong"),
            result.suggestedWordInfoList.drop(2).take(3).map { it.word },
        )

        val layoutHelper = Class.forName("helium314.keyboard.latin.suggestions.SuggestionStripLayoutHelper")
        val positionMethod = layoutHelper.getDeclaredMethod(
            "getPositionInSuggestionStrip",
            Int::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        val centerPosition = 1
        val centerIndex = (0 until result.size).single { index ->
            positionMethod.invoke(null, index, true, true, centerPosition, 0) as Int == centerPosition
        }
        latinIME.mInputLogic.setSuggestedWords(result)
        val composerField = latinIME.mInputLogic.javaClass.getDeclaredField("mWordComposer")
            .apply { isAccessible = true }
        val composer = composerField.get(latinIME.mInputLogic) as WordComposer
        assertEquals(
            composer.getAutoCorrectionOrNull()?.word,
            result.getWord(centerIndex),
            "the strip centre should show what space commits",
        )
        assertEquals("stroke", result.getWord(centerIndex))
    }

    @Test fun modelWordsReadyQueuesPendingStripUpdate() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_SHOW_SUGGESTIONS, false) }
        val editorInfo = EditorInfo().apply { inputType = android.text.InputType.TYPE_CLASS_TEXT }
        Settings.getInstance().loadSettings(
            latinIME,
            Locale.ENGLISH,
            InputAttributes(editorInfo, false, latinIME.packageName),
        )
        val environmentField = latinIME.mInputLogic.javaClass.getDeclaredField("mEnglishModelEnvironment")
            .apply { isAccessible = true }
        val environment = environmentField.get(latinIME.mInputLogic) as EnglishModelEnvironment
        environment.onEnglishModelWordsReady()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            assertTrue(
                latinIME.mHandler.hasPendingUpdateSuggestions(),
                "model-ready refresh must be a queued strip update so space waits for it",
            )
        } finally {
            latinIME.mHandler.cancelUpdateSuggestionStrip()
        }
    }

    @Test fun shiftedTypedWordIsNotDuplicatedByModelWord() {
        facilitator.typedResults = results(
            suggestion("The", 650000, Dictionary.TYPE_MAIN),
            modelSuggestion("the", 199),
        )

        val result = getSuggestedWords("The")
        val theEntries = result.suggestedWordInfoList.filter { it.word.equals("The", ignoreCase = true) }
        assertEquals(1, theEntries.size, result.suggestedWordInfoList.map { it.word }.toString())
    }

    @Test fun modelWordCaseVariantOfExistingSuggestionIsDropped() {
        facilitator.typedResults = results(
            suggestion("store", 650000, Dictionary.TYPE_MAIN),
            modelSuggestion("Store", 199),
        )

        val result = getSuggestedWords("stroe")
        val stores = result.suggestedWordInfoList.filter { it.word.equals("store", ignoreCase = true) }
        assertEquals(1, stores.size, result.suggestedWordInfoList.map { it.word }.toString())
    }

    @Test fun nextWordMergeRemovesCaseInsensitiveDuplicates() {
        facilitator.nextResults = results(
            modelSuggestion("Next", 199),
            suggestion("next", 250, Dictionary.TYPE_USER_HISTORY),
        )

        val result = getSuggestedWords("")
        assertEquals(listOf("Next"), result.suggestedWordInfoList.map { it.word })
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
