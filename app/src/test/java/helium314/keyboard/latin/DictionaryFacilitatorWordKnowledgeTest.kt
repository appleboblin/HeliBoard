// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.latin.common.ComposedData
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.dictionary.ExpandableBinaryDictionary
import helium314.keyboard.latin.english.EnglishModelHolder
import helium314.keyboard.latin.settings.SettingsValuesForSuggestion
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class DictionaryFacilitatorWordKnowledgeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private class FakeMainDictionary(private val words: Set<String>) :
        Dictionary(Dictionary.TYPE_MAIN, Locale.ENGLISH) {
        override fun getSuggestions(
            composedData: ComposedData?,
            ngramContext: NgramContext?,
            proximityInfoHandle: Long,
            settingsValuesForSuggestion: SettingsValuesForSuggestion?,
            sessionId: Int,
            weightForLocale: Float,
            inOutWeightOfLangModelVsSpatialModel: FloatArray?,
        ): ArrayList<SuggestedWordInfo>? = null

        override fun isInDictionary(word: String?): Boolean = word in words
    }

    private class FakeUserHistoryDictionary(
        context: Context,
        private val words: Set<String>,
    ) : ExpandableBinaryDictionary(
        context,
        "test-user-history",
        Locale.ENGLISH,
        Dictionary.TYPE_USER_HISTORY,
        null,
    ) {
        override fun loadInitialContentsLocked() {}

        override fun isInDictionary(word: String?): Boolean = word in words

        override fun isValidWord(word: String?): Boolean = false
    }

    private class FakePersonalDictionary(
        context: Context,
        private val words: Set<String>,
    ) : ExpandableBinaryDictionary(
        context,
        "test-personal-dictionary",
        Locale.ENGLISH,
        Dictionary.TYPE_USER,
        null,
    ) {
        override fun loadInitialContentsLocked() {}

        override fun isInDictionary(word: String?): Boolean = word in words
    }

    private fun dictionaryGroup(
        locale: Locale,
        main: Dictionary,
        subDicts: Map<String, ExpandableBinaryDictionary> = emptyMap(),
    ): Any {
        val groupClass = Class.forName("helium314.keyboard.latin.DictionaryGroup")
        val groupConstructor = groupClass.getDeclaredConstructor(
            Locale::class.java,
            Dictionary::class.java,
            Map::class.java,
            Context::class.java,
            Dictionary::class.java,
        ).apply { isAccessible = true }
        return groupConstructor.newInstance(locale, main, subDicts, context, null)
    }

    @Test fun suggestionWordCheckUsesEnglishGroupMainUserHistoryAndPersonalDictionary() {
        val main = FakeMainDictionary(setOf("tomorrow"))
        val history = FakeUserHistoryDictionary(context, setOf("zqxj"))
        val personal = FakePersonalDictionary(context, setOf("qzx"))
        val englishGroup = dictionaryGroup(
            Locale.ENGLISH,
            main,
            mapOf(
                Dictionary.TYPE_USER_HISTORY to history,
                Dictionary.TYPE_USER to personal,
            ),
        )
        val frenchGroup = dictionaryGroup(
            Locale.FRENCH,
            FakeMainDictionary(setOf("bonjour")),
        )
        val facilitator = DictionaryFacilitatorImpl(
            openEnglishModel = { throw AssertionError("model must not open") },
            englishModelHolder = EnglishModelHolder(),
        )
        val groupsField = DictionaryFacilitatorImpl::class.java.getDeclaredField("dictionaryGroups")
        groupsField.isAccessible = true
        groupsField.set(facilitator, listOf(frenchGroup, englishGroup))

        assertTrue(facilitator.isValidSuggestionWord("tomorrow"))
        assertTrue(facilitator.isValidSuggestionWord("zqxj"))
        assertTrue(facilitator.isValidSuggestionWord("qzx"))
        assertFalse(facilitator.isValidSuggestionWord("tomatories"))
        assertFalse(
            facilitator.isValidSuggestionWord("bonjour"),
            "the check read a non-English dictionary group",
        )
    }
}
