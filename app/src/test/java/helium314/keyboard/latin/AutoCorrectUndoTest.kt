// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.ShadowBinaryDictionaryUtils
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.internal.KeyboardParams
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.common.ComposedData
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.StringUtils
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.dictionary.DictionaryStats
import helium314.keyboard.latin.dictionary.history.UserHistoryDictUtils
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValuesForSuggestion
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import helium314.keyboard.latin.suggestions.SuggestedWords
import helium314.keyboard.latin.suggestions.SuggestionResults
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.preferences.upgradeRestoredSettings
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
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
    ShadowInputMethodService::class,
    ShadowKeyboardSwitcher::class,
    ShadowHandler::class,
    ShadowBinaryDictionaryUtils::class,
    ShadowFacilitator2::class,
])
class AutoCorrectUndoTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private lateinit var fakeFacilitator: FakeFacilitator
    private val dict = Dictionary.PhonyDictionary("null")

    private class FakeDict(
        locale: Locale,
        type: String = TYPE_MAIN,
    ) : Dictionary(type, locale) {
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
        @Volatile
        var typedResults: SuggestionResults =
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
            if (composedData.mTypedWord.isEmpty()) {
                SuggestionResults(18, NgramContext.EMPTY_PREV_WORDS_INFO, false)
            } else {
                typedResults
            }

        override fun isValidSpellingWord(word: String): Boolean = false // the tests type misspelled words
        override fun isValidSuggestionWord(word: String): Boolean = true
        override fun clearUserHistoryDictionary(context: Context) {}
        override fun getDictionaryStats(context: Context): List<DictionaryStats> = emptyList()
    }

    @Before fun setUp() {
        ShadowInputMethodService.reset()
        ShadowFacilitator2.lastAddedWord = ""
        Settings.getInstance().clearSensitiveClipPasted()
        latinIME.prefs().edit { clear() }
        UserHistoryDictUtils.removeAllUserHistoryDictionaries(latinIME)
        fakeFacilitator = FakeFacilitator()
        enableAutocorrect()
        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
    }

    @After fun tearDown() {
        Settings.getInstance().clearSensitiveClipPasted()
        UserHistoryDictUtils.removeAllUserHistoryDictionaries(latinIME)
        ShadowInputMethodService.reset()
        ShadowFacilitator2.lastAddedWord = ""
        latinIME.prefs().edit { clear() }
    }

    private fun enableAutocorrect() {
        latinIME.prefs().edit {
            putBoolean(Settings.PREF_AUTO_CORRECTION, true)
            putBoolean(Settings.PREF_MORE_AUTO_CORRECTION, true)
            putFloat(Settings.PREF_AUTO_CORRECT_CONFIDENCE, 0.9f)
        }
    }

    private fun startField(inputType: Int, imeOptions: Int = 0) {
        ShadowInputMethodService.reset()
        ShadowInputMethodService.currentInputType = inputType
        ShadowInputMethodService.currentImeOptions = imeOptions
        val editorInfo = EditorInfo().apply {
            this.inputType = inputType
            this.imeOptions = imeOptions
        }
        latinIME.mHandler.onStartInput(editorInfo, false)
        latinIME.mHandler.onStartInputView(editorInfo, false)
        latinIME.mInputLogic.mSuggest.setAutoCorrectionThreshold(
            Settings.getValues().mAutoCorrectionThreshold
        )
    }

    private fun setText(text: String) {
        ShadowInputMethodService.text = text
        ShadowInputMethodService.selectionStart = text.length
        ShadowInputMethodService.selectionEnd = text.length
        ShadowInputMethodService.composingStart = -1
        ShadowInputMethodService.composingEnd = -1
        val editorInfo = EditorInfo().apply {
            inputType = ShadowInputMethodService.currentInputType
            imeOptions = ShadowInputMethodService.currentImeOptions
        }
        latinIME.mHandler.onStartInput(editorInfo, false)
        latinIME.mHandler.onStartInputView(editorInfo, false)
        latinIME.mInputLogic.mSuggest.setAutoCorrectionThreshold(
            Settings.getValues().mAutoCorrectionThreshold
        )
    }

    private fun input(char: Char) {
        latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(char.code))
    }

    private fun input(text: String) = text.forEach { input(it) }

    private fun delete() {
        latinIME.onEvent(
            Event.createSoftwareKeypressEvent(
                Event.NOT_A_CODE_POINT,
                KeyCode.DELETE,
                0,
                Constants.NOT_A_COORDINATE,
                Constants.NOT_A_COORDINATE,
                false
            )
        )
    }

    private fun offerSuggestions(
        typed: String,
        corrected: String,
        extras: List<String> = emptyList(),
        willAutoCorrect: Boolean = true,
    ): SuggestedWords {
        val typedInfo = SuggestedWordInfo(typed, "", 0, 0, dict, 0, 0)
        val correctedInfo = SuggestedWordInfo(corrected, "", 0, 0, dict, 0, 0)
        val infos = ArrayList<SuggestedWordInfo>()
        infos.add(typedInfo)
        infos.add(correctedInfo)
        extras.forEach { infos.add(SuggestedWordInfo(it, "", 0, 0, dict, 0, 0)) }
        val suggestions = SuggestedWords(
            infos,
            null,
            typedInfo,
            false,
            willAutoCorrect,
            false,
            InputStyle.NONE,
            0
        )
        latinIME.mInputLogic.setSuggestedWords(suggestions)
        return suggestions
    }

    private fun offerAutocorrect(typed: String, corrected: String): SuggestedWords =
        offerSuggestions(typed, corrected)

    private fun pickFromStrip(
        typed: String,
        corrected: String,
        extras: List<String> = emptyList(),
        pickIndex: Int,
        willAutoCorrect: Boolean = false,
    ) {
        setText("")
        input(typed)
        val suggestions = offerSuggestions(typed, corrected, extras, willAutoCorrect)
        latinIME.pickSuggestionManually(suggestions.getInfo(pickIndex))
    }

    private fun pickBlockedCorrection(typed: String, corrected: String) =
        pickFromStrip(typed, corrected, pickIndex = 1)

    private fun undoByBackspace(typed: String, corrected: String) {
        setText("")
        input(typed)
        offerAutocorrect(typed, corrected)
        input(' ')
        assertEquals("$corrected ", ShadowInputMethodService.text)
        delete()
        assertEquals(typed, ShadowInputMethodService.text)
    }

    private fun undoByStrip(typed: String, corrected: String) {
        setText("")
        input(typed)
        val suggestions = offerAutocorrect(typed, corrected)
        latinIME.pickSuggestionManually(suggestions.getInfo(0))
    }

    private fun suggestion(word: String, score: Int = 700000, dictType: String = Dictionary.TYPE_MAIN) =
        SuggestedWordInfo(
            word,
            "",
            score,
            SuggestedWordInfo.KIND_FLAG_APPROPRIATE_FOR_AUTO_CORRECTION,
            FakeDict(Locale.ENGLISH, dictType),
            0,
            0,
        )

    private fun suggestedWords(
        typedWord: String,
        correctedWord: String,
        extraSuggestions: List<SuggestedWordInfo> = emptyList(),
    ): SuggestedWords {
        fakeFacilitator.typedResults = SuggestionResults(
            18,
            NgramContext.EMPTY_PREV_WORDS_INFO,
            false
        ).apply {
            add(suggestion(correctedWord))
            addAll(extraSuggestions)
        }
        latinIME.mInputLogic.setFacilitator(fakeFacilitator)
        latinIME.mInputLogic.mSuggest.setAutoCorrectionThreshold(
            Settings.getValues().mAutoCorrectionThreshold
        )
        val composer = WordComposer()
        StringUtils.toCodePointArray(typedWord).forEach {
            val event = Event.createEventForCodePointFromAlreadyTypedText(
                it,
                Constants.NOT_A_COORDINATE,
                Constants.NOT_A_COORDINATE
            )
            composer.applyProcessedEvent(composer.processEvent(event))
        }
        composer.adviseCapitalizedModeBeforeFetchingSuggestions(CapsMode.OFF)
        val params = KeyboardParams()
        params.GRID_HEIGHT = 1
        params.GRID_WIDTH = 1
        params.mId = KeyboardLayoutSet.getFakeKeyboardId(KeyboardElement.ALPHABET)
        latinIME.mInputLogic.mSuggest.clearNextWordSuggestionsCache()
        return latinIME.mInputLogic.mSuggest.getSuggestedWords(
            composer,
            null,
            NgramContext.EMPTY_PREV_WORDS_INFO,
            Keyboard(params),
            Settings.getValues().mSettingsValuesForSuggestion,
            Settings.getValues().mAutoCorrectEnabled,
            InputStyle.NONE,
            0
        )
    }

    private fun autoCorrects(typedWord: String, correctedWord: String): Boolean =
        suggestedWords(typedWord, correctedWord).willAutoCorrect

    @Test fun afterTwoUndosWordIsStillCorrectedAndAfterThirdItIsNot() {
        assertTrue(autoCorrects("teh", "the"))
        undoByBackspace("teh", "the")
        assertTrue(autoCorrects("teh", "the"))
        undoByBackspace("teh", "the")
        assertTrue(autoCorrects("teh", "the"), "two undos must not stop the autocorrection")

        undoByBackspace("teh", "the")
        val result = suggestedWords("teh", "the")
        assertFalse(result.willAutoCorrect, "the third undo must stop the autocorrection")
        assertTrue(
            result.suggestedWordInfoList.any { it.word == "the" },
            "the correction must still be shown as a normal suggestion: $result",
        )
    }

    @Test fun anotherTypedWordIsStillCorrected() {
        undoByBackspace("teh", "the")
        undoByBackspace("teh", "the")
        undoByBackspace("teh", "the")
        assertFalse(autoCorrects("teh", "the"))
        assertTrue(autoCorrects("recieve", "receive"), "other typed words must be unaffected")
    }

    @Test fun caseIsIgnoredWhenCountingUndos() {
        undoByStrip("Teh", "The")
        undoByBackspace("teh", "the")
        undoByBackspace("TEH", "THE")
        assertFalse(autoCorrects("teh", "the"), "the pair is the same ignoring case")
        assertFalse(autoCorrects("Teh", "The"))
    }

    @Test fun pickingTypedWordFromStripCountsAsAnUndo() {
        undoByStrip("teh", "the")
        undoByStrip("teh", "the")
        assertTrue(autoCorrects("teh", "the"))
        undoByStrip("teh", "the")
        assertFalse(autoCorrects("teh", "the"))
    }

    @Test fun countsSurviveAReload() {
        undoByBackspace("teh", "the")
        undoByBackspace("teh", "the")
        assertTrue(autoCorrects("teh", "the"))

        // A new Suggest instance, as after a restart, reads the stored counts back.
        fakeFacilitator = FakeFacilitator()
        assertTrue(autoCorrects("teh", "the"), "two undos must survive the reload")

        undoByBackspace("teh", "the")
        assertFalse(autoCorrects("teh", "the"), "the stored third undo must survive the reload")
    }

    @Test fun incognitoFieldDoesNotCountUndos() {
        undoByBackspace("teh", "the")
        undoByBackspace("teh", "the")

        latinIME.prefs().edit { putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, true) }
        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        undoByBackspace("teh", "the")
        undoByBackspace("teh", "the")
        undoByBackspace("teh", "the")
        assertTrue(autoCorrects("teh", "the"), "an incognito field must not count undos")

        latinIME.prefs().edit { putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, false) }
        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        assertTrue(autoCorrects("teh", "the"), "still only two undos were counted")
        undoByBackspace("teh", "the")
        assertFalse(autoCorrects("teh", "the"))
    }

    @Test fun noLearningFieldDoesNotCountUndos() {
        undoByBackspace("teh", "the")
        undoByBackspace("teh", "the")

        startField(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT,
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        )
        undoByBackspace("teh", "the")
        undoByBackspace("teh", "the")
        undoByBackspace("teh", "the")
        assertTrue(autoCorrects("teh", "the"), "a no-learning field must not count undos")

        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        assertTrue(autoCorrects("teh", "the"))
        undoByBackspace("teh", "the")
        assertFalse(autoCorrects("teh", "the"))
    }

    @Test fun passwordFieldDoesNotCountUndos() {
        undoByBackspace("teh", "the")
        undoByBackspace("teh", "the")

        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        repeat(3) { revertAutocorrectInCurrentField("teh", "the") }
        assertTrue(autoCorrects("teh", "the"), "a password field must not count undos")

        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        assertTrue(autoCorrects("teh", "the"))
        undoByBackspace("teh", "the")
        assertFalse(autoCorrects("teh", "the"))
    }

    private fun revertAutocorrectInCurrentField(typed: String, corrected: String) {
        setText("$corrected ")
        latinIME.mInputLogic.mLastComposedWord = LastComposedWord(
            ArrayList(),
            null,
            typed,
            corrected,
            " ",
            NgramContext.EMPTY_PREV_WORDS_INFO,
            CapsMode.OFF
        )
        delete()
        assertEquals(typed, ShadowInputMethodService.text)
    }

    @Test fun englishModelOnStillStopsTheBlockedAutocorrection() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_USE_ENGLISH_MODEL, true) }
        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        undoByBackspace("teh", "the")
        undoByBackspace("teh", "the")
        undoByBackspace("teh", "the")
        val result = suggestedWords(
            "teh",
            "the",
            listOf(suggestion("then", 199, Dictionary.TYPE_MODEL)),
        )
        assertFalse(result.willAutoCorrect, "a model word must not be the autocorrection")
        assertTrue(result.suggestedWordInfoList.any { it.word == "the" })
        assertTrue(result.suggestedWordInfoList.any { it.word == "then" })
    }

    @Test fun clearingLearnedDataResetsTheCounts() {
        undoByBackspace("teh", "the")
        undoByBackspace("teh", "the")
        undoByBackspace("teh", "the")
        assertFalse(autoCorrects("teh", "the"))

        latinIME.prefs().edit { putBoolean(Settings.PREF_KEY_USE_PERSONALIZED_DICTS, false) }
        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        latinIME.prefs().edit { putBoolean(Settings.PREF_KEY_USE_PERSONALIZED_DICTS, true) }
        startField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        assertTrue(
            autoCorrects("teh", "the"),
            "turning Personalized suggestions off clears the undo counts",
        )
    }

    @Test fun pickingBlockedCorrectionThreeTimesUnblocksAndNewUndosBlockAgain() {
        repeat(3) { undoByBackspace("teh", "the") }
        assertFalse(autoCorrects("teh", "the"))

        pickBlockedCorrection("teh", "the")
        pickBlockedCorrection("teh", "the")
        assertFalse(
            autoCorrects("teh", "the"),
            "two picks of the blocked correction must leave it blocked",
        )

        pickBlockedCorrection("teh", "the")
        assertTrue(
            autoCorrects("teh", "the"),
            "the third pick of the blocked correction must let autocorrect make it again",
        )

        undoByBackspace("teh", "the")
        assertTrue(autoCorrects("teh", "the"), "one undo after unblocking must not block it")
        undoByBackspace("teh", "the")
        assertTrue(autoCorrects("teh", "the"), "two undos after unblocking must not block it")
        undoByBackspace("teh", "the")
        assertFalse(autoCorrects("teh", "the"), "three new undos must block it again")
    }

    @Test fun pickingADifferentSuggestionDoesNotUnblockTheBlockedCorrection() {
        repeat(3) { undoByBackspace("teh", "the") }
        assertFalse(autoCorrects("teh", "the"))

        repeat(3) {
            pickFromStrip("teh", "the", extras = listOf("then"), pickIndex = 2)
        }
        assertFalse(
            autoCorrects("teh", "the"),
            "picking a different suggestion must not count toward unblocking",
        )

        pickBlockedCorrection("teh", "the")
        pickBlockedCorrection("teh", "the")
        assertFalse(autoCorrects("teh", "the"), "only two blocked correction picks so far")
        pickBlockedCorrection("teh", "the")
        assertTrue(autoCorrects("teh", "the"))
    }

    @Test fun pickingTheCorrectionThatDiffersOnlyInCaseIsNotAnUndo() {
        repeat(3) {
            pickFromStrip("english", "English", pickIndex = 1, willAutoCorrect = true)
        }
        assertTrue(
            autoCorrects("english", "English"),
            "picking the offered correction that differs only in case must not count as an undo",
        )
    }

    @Test fun sensitivePasteSessionDoesNotCountBlockedCorrectionPicks() {
        repeat(3) { undoByBackspace("teh", "the") }
        assertFalse(autoCorrects("teh", "the"))

        val inputType = ShadowInputMethodService.currentInputType
        Settings.getInstance().setSensitiveClipPasted(null, 0, inputType)
        try {
            assertTrue(Settings.getValues().mIncognitoModeEnabled)
            repeat(3) { pickBlockedCorrection("teh", "the") }
        } finally {
            Settings.getInstance().clearSensitiveClipPasted()
        }
        assertFalse(
            autoCorrects("teh", "the"),
            "picks in a sensitive-paste session must not count toward unblocking",
        )
        repeat(2) { pickBlockedCorrection("teh", "the") }
        assertFalse(autoCorrects("teh", "the"), "only two picks outside the session so far")
        pickBlockedCorrection("teh", "the")
        assertTrue(autoCorrects("teh", "the"))
    }

    @Test fun undoCountsAreStoredInTheNoBackupDirectory() {
        undoByBackspace("teh", "the")
        val name = "autocorrect_undo_counts.txt"
        assertTrue(
            File(latinIME.noBackupFilesDir, name).isFile,
            "undo counts must be stored in noBackupFilesDir",
        )
        assertFalse(
            File(latinIME.filesDir, name).exists(),
            "undo counts must not be stored in filesDir",
        )
    }

    @Test fun failedReadDoesNotOverwriteStoredCounts() {
        undoByBackspace("teh", "the")
        undoByBackspace("teh", "the")
        val name = "autocorrect_undo_counts.txt"
        val file = listOf(
            File(latinIME.noBackupFilesDir, name),
            File(latinIME.filesDir, name),
        ).firstOrNull { it.isFile }
        assertTrue(file != null, "the counts file must exist")
        val countFile = file
        val stored = countFile.readText()
        assertTrue(file.setReadable(false, false), "could not make the counts file unreadable")
        try {
            // A fresh Suggest has a history that has not loaded the file yet.
            val fresh = FakeFacilitator()
            latinIME.mInputLogic.setFacilitator(fresh)
            fakeFacilitator = fresh
            latinIME.mInputLogic.mSuggest.recordAutoCorrectUndo(
                Settings.getValues(), "teh", "the"
            )
        } finally {
            file.setReadable(true, false)
        }
        assertEquals(stored, file.readText(), "a failed read must not overwrite the stored counts")
    }

    @Test fun restoringSettingsClearsTheUndoCounts() {
        repeat(3) { undoByBackspace("teh", "the") }
        assertFalse(autoCorrects("teh", "the"))

        upgradeRestoredSettings(latinIME)
        assertTrue(
            autoCorrects("teh", "the"),
            "restoring a settings backup must clear the undo counts",
        )
    }
}
