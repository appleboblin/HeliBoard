// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard

import android.graphics.Paint
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.keyboard.Key
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardId
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.PopupKeysKeyboard
import helium314.keyboard.keyboard.internal.KeyboardParams
import helium314.keyboard.keyboard.internal.PopupKeySpec
import helium314.keyboard.keyboard.internal.keyboard_parser.KeyboardParser
import helium314.keyboard.keyboard.internal.keyboard_parser.LayoutParser
import helium314.keyboard.keyboard.internal.keyboard_parser.LocaleKeyboardInfos
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.LocaleUtils.constructLocale
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValues
import helium314.keyboard.latin.utils.LayoutType
import helium314.keyboard.latin.utils.POPUP_KEYS_LAYOUT
import helium314.keyboard.latin.utils.SubtypeLocaleUtils.displayName
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.mainLayoutNameOrQwerty
import helium314.keyboard.latin.utils.prefs
import java.util.Locale
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowInputMethodManager2::class])
class ZhuyinLayoutTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val zhuyinSubtype = SubtypeSettings
        .getResourceSubtypesForLocale("zh-TW".constructLocale())
        .first { it.mainLayoutNameOrQwerty() == "zhuyin" }

    private fun settingsValues(numberRow: Boolean, numberRowInSymbols: Boolean): SettingsValues {
        val prefs = latinIME.prefs()
        SubtypeSettings.addEnabledSubtype(prefs, zhuyinSubtype)
        SubtypeSettings.setSelectedSubtype(prefs, zhuyinSubtype)
        prefs.edit()
            .putBoolean(Settings.PREF_SHOW_NUMBER_ROW, numberRow)
            .putBoolean(Settings.PREF_SHOW_NUMBER_ROW_IN_SYMBOLS, numberRowInSymbols)
            .apply()
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        return SettingsValues(
            latinIME,
            prefs,
            latinIME.resources,
            InputAttributes(editorInfo, false, latinIME.packageName)
        )
    }

    private fun keyboardParams(
        element: KeyboardElement,
        subtype: RichInputMethodSubtype = RichInputMethodSubtype.get(zhuyinSubtype),
        settings: SettingsValues? = null
    ): KeyboardParams {
        val layoutSetParams = KeyboardLayoutSet.Params().apply {
            editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
            this.subtype = subtype
            settingsValues = settings
            keyboardWidth = 1000
            keyboardHeight = 1000
        }
        return KeyboardParams().apply {
            mId = KeyboardId(element, layoutSetParams)
            mPopupKeyOrder.add(POPUP_KEYS_LAYOUT)
            mPopupKeyHintOrder.add(POPUP_KEYS_LAYOUT)
            LocaleKeyboardInfos.addLocaleKeyTextsToParams(latinIME, this, LocaleKeyboardInfos.POPUP_KEYS_NORMAL)
        }
    }

    private fun rowsOf(type: LayoutType, params: KeyboardParams) =
        LayoutParser.parseLayout(type, params, latinIME)
            .map { row -> row.mapNotNull { it.compute(params)?.toKeyParams(params) } }

    @After fun resetPrefs() {
        latinIME.prefs().edit { clear() }
        SubtypeSettings.reloadEnabledSubtypes(latinIME)
    }

    @Test fun subtypeEntryPointsAtTheNewLayouts() {
        assertEquals("subtype_zhuyin", latinIME.resources.getResourceEntryName(zhuyinSubtype.nameResId))
        assertEquals("zhuyin", zhuyinSubtype.mainLayoutNameOrQwerty())
        val subtype = RichInputMethodSubtype.get(zhuyinSubtype)
        assertEquals("zhuyin_symbols", subtype.layouts[LayoutType.SYMBOLS])
        assertEquals("zhuyin_symbols_shift", subtype.layouts[LayoutType.MORE_SYMBOLS])
        assertEquals("functional_keys_zhuyin", subtype.layouts[LayoutType.FUNCTIONAL])
        assertTrue(subtype.hasExtraValue(Constants.Subtype.ExtraValue.BUILT_IN_NUMBER_ROW))
        assertTrue(subtype.hasExtraValue(Constants.Subtype.ExtraValue.NO_SHIFT_KEY))
        assertFalse(zhuyinSubtype.isAsciiCapable)
    }

    @Test fun namesInSettingsAndOnSpaceBar() {
        assertEquals("Chinese, Traditional - Zhuyin", zhuyinSubtype.displayName())
        val subtype = RichInputMethodSubtype.get(zhuyinSubtype)
        assertEquals("繁體注音", subtype.middleDisplayName)
        assertEquals("繁體注音", subtype.fullDisplayName)
    }

    @Test fun lettersLayoutRows() {
        val rows = rowsOf(LayoutType.MAIN, keyboardParams(KeyboardElement.ALPHABET))
        assertEquals(4, rows.size)

        val zhuyinTop = listOf("ㄅ", "ㄉ", "ˇ", "ˋ", "ㄓ", "ˊ", "˙", "ㄚ", "ㄞ", "ㄢ")
        assertEquals(zhuyinTop, rows[0].map { it.mLabel })
        assertEquals(listOf("ㄆ", "ㄊ", "ㄍ", "ㄐ", "ㄔ", "ㄗ", "ㄧ", "ㄛ", "ㄟ", "ㄣ"), rows[1].map { it.mLabel })
        assertEquals(listOf("ㄇ", "ㄋ", "ㄎ", "ㄑ", "ㄕ", "ㄘ", "ㄨ", "ㄜ", "ㄠ", "ㄤ"), rows[2].map { it.mLabel })
        assertEquals(listOf("ㄈ", "ㄌ", "ㄏ", "ㄒ", "ㄖ", "ㄙ", "ㄩ", "ㄝ", "ㄡ", "ㄥ"), rows[3].map { it.mLabel })

        // every key types its Zhuyin symbol
        zhuyinTop.forEachIndexed { index, label -> assertEquals(label.codePointAt(0), rows[0][index].mCode) }

        // hints and popup keys are the Latin key and its shifted form
        val first = rows[0][0]
        assertEquals("1", first.mHintLabel)
        assertEquals(listOf("1", "!"), first.mPopupKeys?.map { it.mLabel })
        assertEquals(listOf('1'.code, '!'.code), first.mPopupKeys?.map { it.mCode })
        val last = rows[0][9]
        assertEquals("0", last.mHintLabel)
        assertEquals(listOf("0", ")"), last.mPopupKeys?.map { it.mLabel })
        assertEquals('ㄢ'.code, last.mCode)

        val qKey = rows[1][0]
        assertEquals("q", qKey.mHintLabel)
        assertEquals(listOf("q", "Q"), qKey.mPopupKeys?.map { it.mLabel })
        assertEquals(listOf('q'.code, 'Q'.code), qKey.mPopupKeys?.map { it.mCode })
        assertEquals("p", rows[1][9].mHintLabel)
        assertEquals(listOf("p", "P"), rows[1][9].mPopupKeys?.map { it.mLabel })

        val semicolonKey = rows[2][9]
        assertEquals(";", semicolonKey.mHintLabel)
        assertEquals(listOf(";", ":"), semicolonKey.mPopupKeys?.map { it.mLabel })
        assertEquals('ㄤ'.code, semicolonKey.mCode)
        val slashKey = rows[3][9]
        assertEquals("/", slashKey.mHintLabel)
        assertEquals(listOf("/", "?"), slashKey.mPopupKeys?.map { it.mLabel })
        assertEquals('ㄥ'.code, slashKey.mCode)
    }

    @Test fun lettersLayoutHasNoShiftOrDeleteKey() {
        val keys = rowsOf(LayoutType.MAIN, keyboardParams(KeyboardElement.ALPHABET)).flatten()
        assertTrue(keys.none { it.mCode == KeyCode.SHIFT || it.mCode == KeyCode.DELETE })
        assertEquals(40, keys.size)
    }

    @Test fun symbolsLayoutRows() {
        val rows = rowsOf(LayoutType.SYMBOLS, keyboardParams(KeyboardElement.SYMBOLS))
        assertEquals(3, rows.size)
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"), rows[0].map { it.mLabel })
        assertEquals(listOf("@", "#", "$", "_", "&", "-", "+", "(", ")", "/"), rows[1].map { it.mLabel })
        assertEquals(listOf("、", "“", "”", ":", ";", "!", "?"), rows[2].drop(1).dropLast(1).map { it.mLabel })

        val minus = rows[1][5]
        assertEquals(listOf("–", "—", "·"), minus.mPopupKeys?.map { it.mLabel })
        val shift = rows[2].first()
        assertEquals(KeyCode.SHIFT, shift.mCode)
        assertEquals("shift_key", shift.mIconName)
        val delete = rows[2].last()
        assertEquals(KeyCode.DELETE, delete.mCode)
        assertEquals("delete_key", delete.mIconName)
    }

    @Test fun shiftedSymbolsLayoutRows() {
        val rows = rowsOf(LayoutType.MORE_SYMBOLS, keyboardParams(KeyboardElement.SYMBOLS_SHIFTED))
        assertEquals(3, rows.size)
        assertEquals(listOf("~", "`", "|", "•", "√", "π", "÷", "×", "*", "§"), rows[0].map { it.mLabel })
        assertEquals(listOf("£", "¢", "%", "^", "°", "=", "{", "}", "\\"), rows[1].map { it.mLabel })
        assertEquals(listOf("%", "‘", "’", "™", "✓", "[", "]"), rows[2].drop(1).dropLast(1).map { it.mLabel })
        assertEquals(listOf("‰"), rows[1][2].mPopupKeys?.map { it.mLabel })
        assertEquals(KeyCode.SHIFT, rows[2].first().mCode)
        assertEquals(KeyCode.DELETE, rows[2].last().mCode)
    }

    @Test fun bottomRowForLetters() {
        val row = rowsOf(LayoutType.FUNCTIONAL, keyboardParams(KeyboardElement.ALPHABET)).single()
        assertEquals(7, row.size)
        assertEquals(KeyCode.SYMBOL_ALPHA, row[0].mCode)
        assertEquals("，", row[1].mLabel)
        assertEquals('，'.code, row[1].mCode)
        assertEquals("。", row[1].mHintLabel)
        assertEquals("。", row[1].mPopupKeys?.first()?.mLabel)
        assertEquals(KeyCode.EMOJI, row[2].mCode)
        assertEquals(Constants.CODE_SPACE, row[3].mCode)
        assertEquals("ㄦ", row[4].mLabel)
        assertEquals('ㄦ'.code, row[4].mCode)
        assertEquals("-", row[4].mHintLabel)
        assertEquals(listOf("-", "_"), row[4].mPopupKeys?.map { it.mLabel })
        assertEquals(KeyCode.DELETE, row[5].mCode)
        assertEquals(Constants.CODE_ENTER, row[6].mCode)
        // long-press Enter's first key commits the raw reading (Shift+Enter)
        assertEquals("注音", row[6].mPopupKeys?.first()?.mLabel)
        assertEquals(KeyCode.SHIFT_ENTER, row[6].mPopupKeys?.first()?.mCode)
    }

    @Test fun commaKeyPopupMatchesGboard() {
        val settings = settingsValues(numberRow = false, numberRowInSymbols = false)
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        val keyboard = KeyboardLayoutSet.Builder(latinIME, editorInfo, settings)
            .setSubtype(RichInputMethodSubtype.get(zhuyinSubtype))
            .setKeyboardGeometry(1080, 800)
            .build()
            .getKeyboard(KeyboardElement.ALPHABET)
        val key = keyboard.sortedKeys.first { it.label == "，" }

        // tapping still types ，, and the hint is the default long-press key
        assertEquals('，'.code, key.code)
        assertEquals("。", key.hintLabel)
        val popups = key.popupKeys!!
        assertEquals("。", popups[0].mLabel)
        assertEquals('。'.code, popups[0].mCode)

        // the full popup, bottom row first as it is shown nearest the key
        assertEquals(
            listOf(
                "。", "!", ".", "?", "、", "「", "」",
                "……", "『", "』", ":", ";", "XD", ":P",
                ":)", ":D", ":(", "^_^", null, null
            ),
            popups.map { it.mLabel }
        )
        assertEquals(listOf("settings", "clipboard"), popups.takeLast(2).map { it.mIconName })
        assertEquals(KeyCode.SETTINGS, popups[18].mCode)
        assertEquals(KeyCode.CLIPBOARD, popups[19].mCode)

        // emoticons and …… type their whole text
        assertEquals(
            listOf("……", "XD", ":P", ":)", ":D", ":(", "^_^"),
            popups.filter { it.mCode == KeyCode.MULTIPLE_CODE_POINTS }.map { it.mOutputText }
        )

        // the panel keeps this order in 7 columns, with the bottom row nearest the key
        val popupKeyboard = PopupKeysKeyboard.Builder(latinIME, key, keyboard, false, 0, 0, Paint()).build()
        val popupKeySpecs = popupKeyboard.sortedKeys.filterNot { it.isSpacer }
        val rows = popupKeySpecs
            .groupBy { it.y }
            .toSortedMap(compareByDescending { it })
            .values.map { row -> row.sortedBy { it.x }.map { it.label ?: it.iconName } }
        assertEquals(
            listOf(
                listOf("。", "!", ".", "?", "、", "「", "」"),
                listOf("……", "『", "』", ":", ";", "XD", ":P"),
                listOf(":)", ":D", ":(", "^_^", "settings", "clipboard")
            ),
            rows
        )

        // long-press and release picks the key at the default position, which is 。
        val bottomRow = popupKeySpecs.filter { it.y == popupKeySpecs.maxOf { key -> key.y } }.sortedBy { it.x }
        val defaultX = popupKeyboard.defaultCoordX
        assertEquals("。", bottomRow.first { defaultX >= it.x && defaultX < it.x + it.width }.label)
    }

    @Test fun bottomRowForSymbols() {
        val rows = rowsOf(LayoutType.FUNCTIONAL, keyboardParams(KeyboardElement.SYMBOLS)).single()
        assertEquals(6, rows.size)
        assertEquals("返回", rows[0].mLabel)
        assertEquals(KeyCode.SYMBOL_ALPHA, rows[0].mCode)
        assertEquals(",", rows[1].mLabel)
        assertEquals(',', rows[1].mCode.toChar())
        assertEquals("12/34", rows[2].mLabel)
        assertEquals(KeyCode.NUMPAD, rows[2].mCode)
        assertEquals(Constants.CODE_SPACE, rows[3].mCode)
        assertEquals(".", rows[4].mLabel)
        assertEquals(Constants.CODE_PERIOD, rows[4].mCode)
        assertEquals(Constants.CODE_ENTER, rows[5].mCode)
        // long-press Enter on the symbol page also commits the raw reading
        assertEquals("注音", rows[5].mPopupKeys?.first()?.mLabel)
        assertEquals(KeyCode.SHIFT_ENTER, rows[5].mPopupKeys?.first()?.mCode)
    }

    @Test fun bottomRowForShiftedSymbols() {
        val row = rowsOf(LayoutType.FUNCTIONAL, keyboardParams(KeyboardElement.SYMBOLS_SHIFTED)).single()
        assertEquals(6, row.size)
        assertEquals("返回", row[0].mLabel)
        assertEquals("<", row[1].mLabel)
        assertEquals('>', row[4].mCode.toChar())
        assertEquals(KeyCode.NUMPAD, row[2].mCode)
        assertEquals("注音", row[5].mPopupKeys?.first()?.mLabel)
        assertEquals(KeyCode.SHIFT_ENTER, row[5].mPopupKeys?.first()?.mCode)
    }

    @Test fun enterLongPressPopupLooksLikeTheActionKey() {
        val settings = settingsValues(numberRow = false, numberRowInSymbols = false)
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        val keyboard = KeyboardLayoutSet.Builder(latinIME, editorInfo, settings)
            .setSubtype(RichInputMethodSubtype.get(zhuyinSubtype))
            .setKeyboardGeometry(1080, 800)
            .build()
            .getKeyboard(KeyboardElement.ALPHABET)
        val enter = keyboard.sortedKeys.first { it.code == Constants.CODE_ENTER }
        assertTrue(enter.hasActionKeyPopups())

        val popupKeyboard = PopupKeysKeyboard.Builder(latinIME, enter, keyboard, false, 0, 0, Paint()).build()
        val popup = popupKeyboard.sortedKeys.first { it.label == "注音" }
        assertEquals(Key.BACKGROUND_TYPE_ACTION, popup.backgroundType)

        // Releasing without moving takes the key at the default position, 注音.
        val bottomRow = popupKeyboard.sortedKeys.filterNot { it.isSpacer }
            .filter { it.y == popupKeyboard.sortedKeys.filterNot { key -> key.isSpacer }.maxOf { key -> key.y } }
            .sortedBy { it.x }
        val defaultX = popupKeyboard.defaultCoordX
        assertEquals("注音", bottomRow.first { defaultX >= it.x && defaultX < it.x + it.width }.label)
    }

    @Test fun otherActionKeysKeepUpstreamPopupColours() {
        val settings = settingsValues(numberRow = false, numberRowInSymbols = false)
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }

        // A label popup on a non-Zhuyin action key keeps the normal popup
        // colours, as it did upstream.
        val englishSubtype = RichInputMethodSubtype.get(
            SubtypeSettings.getResourceSubtypesForLocale("en-US".constructLocale())
                .first { it.mainLayoutNameOrQwerty() == "qwerty" }
        )
        val englishKeyboard = KeyboardLayoutSet.Builder(latinIME, editorInfo, settings)
            .setSubtype(englishSubtype)
            .setKeyboardGeometry(1080, 800)
            .build()
            .getKeyboard(KeyboardElement.ALPHABET)
        val englishEnter = englishKeyboard.sortedKeys.first { it.code == Constants.CODE_ENTER }
        // Upstream still gives action keys with icon popups the action popup colours.
        assertTrue(englishEnter.hasActionKeyPopups())
        val actionKeyWithLabelPopup = Key(
            englishEnter,
            arrayOf(PopupKeySpec("abc", false, Locale.ENGLISH)),
            null,
            Key.BACKGROUND_TYPE_ACTION,
            Constants.CODE_ENTER,
            null
        )
        assertFalse(actionKeyWithLabelPopup.hasActionKeyPopups())
        val otherPopupKeyboard = PopupKeysKeyboard.Builder(
            latinIME, actionKeyWithLabelPopup, englishKeyboard, false, 0, 0, Paint()
        ).build()
        assertEquals(
            Key.BACKGROUND_TYPE_NORMAL,
            otherPopupKeyboard.sortedKeys.first { it.label == "abc" }.backgroundType
        )

        // Zhuyin's Enter keeps the action popup colours for its 注音 label popup.
        val zhuyinKeyboard = KeyboardLayoutSet.Builder(latinIME, editorInfo, settings)
            .setSubtype(RichInputMethodSubtype.get(zhuyinSubtype))
            .setKeyboardGeometry(1080, 800)
            .build()
            .getKeyboard(KeyboardElement.ALPHABET)
        val zhuyinEnter = zhuyinKeyboard.sortedKeys.first { it.code == Constants.CODE_ENTER }
        assertTrue(zhuyinEnter.hasActionKeyPopups())
        val zhuyinPopupKeyboard = PopupKeysKeyboard.Builder(
            latinIME, zhuyinEnter, zhuyinKeyboard, false, 0, 0, Paint()
        ).build()
        assertEquals(
            Key.BACKGROUND_TYPE_ACTION,
            zhuyinPopupKeyboard.sortedKeys.first { it.label == "注音" }.backgroundType
        )
    }

    private fun buildAllKeyboards(settings: SettingsValues) {
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        listOf(
            KeyboardElement.ALPHABET,
            KeyboardElement.ALPHABET_AUTOMATIC_SHIFTED,
            KeyboardElement.SYMBOLS,
            KeyboardElement.SYMBOLS_SHIFTED
        ).forEach { element ->
            val layoutSet = KeyboardLayoutSet.Builder(latinIME, editorInfo, settings)
                .setSubtype(RichInputMethodSubtype.get(zhuyinSubtype))
                .setKeyboardGeometry(1080, 800)
                .build()
            assertTrue(layoutSet.getKeyboard(element).sortedKeys.isNotEmpty())
        }
    }

    @Test fun keyboardsBuild() {
        buildAllKeyboards(settingsValues(numberRow = false, numberRowInSymbols = false))
    }

    @Test fun keyboardsBuildInLandscape() {
        RuntimeEnvironment.setQualifiers("+land")
        try {
            buildAllKeyboards(settingsValues(numberRow = false, numberRowInSymbols = false))
        } finally {
            RuntimeEnvironment.setQualifiers("+port")
        }
    }

    @Test fun automaticShiftKeepsLatinHintsLowercase() {
        val rows = rowsOf(LayoutType.MAIN, keyboardParams(KeyboardElement.ALPHABET_AUTOMATIC_SHIFTED))
        val qKey = rows[1][0]
        assertEquals("q", qKey.mHintLabel)
        assertEquals(listOf("q", "Q"), qKey.mPopupKeys?.map { it.mLabel })
        val semicolonKey = rows[2][9]
        assertEquals(";", semicolonKey.mHintLabel)
        assertEquals(listOf(";", ":"), semicolonKey.mPopupKeys?.map { it.mLabel })
        val slashKey = rows[3][9]
        assertEquals("/", slashKey.mHintLabel)
        assertEquals(listOf("/", "?"), slashKey.mPopupKeys?.map { it.mLabel })
    }

    @Test fun builtKeysOnlyHaveExplicitPopups() {
        val settings = settingsValues(numberRow = false, numberRowInSymbols = false)
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        val keyboard = KeyboardLayoutSet.Builder(latinIME, editorInfo, settings)
            .setSubtype(RichInputMethodSubtype.get(zhuyinSubtype))
            .setKeyboardGeometry(1080, 800)
            .build()
            .getKeyboard(KeyboardElement.ALPHABET)
        fun popups(label: String) = keyboard.sortedKeys.first { it.label == label }
            .popupKeys?.map { it.mLabel ?: it.mIconName }
        assertEquals(listOf("1", "!"), popups("ㄅ"))
        assertEquals(listOf("q", "Q"), popups("ㄆ"))
        assertEquals(listOf(";", ":"), popups("ㄤ"))
        assertEquals(listOf("/", "?"), popups("ㄥ"))
    }

    @Test fun numberRowSettingDoesNotAddRowToZhuyin() {
        val settings = settingsValues(numberRow = true, numberRowInSymbols = true)

        val alphabetRows = KeyboardParser(keyboardParams(KeyboardElement.ALPHABET, settings = settings), latinIME).parseLayout()
        val alphabetKeys = alphabetRows.map { row -> row.filterNot { it.isSpacer } }
        assertEquals(5, alphabetKeys.size) // 4 Zhuyin rows + the functional bottom row
        assertEquals("ㄅ", alphabetKeys[0][0].mLabel)
        assertEquals(10, alphabetKeys[0].size)
        assertEquals(listOf("1", "!"), alphabetKeys[0][0].mPopupKeys?.map { it.mLabel })

        val symbolsRows = KeyboardParser(keyboardParams(KeyboardElement.SYMBOLS, settings = settings), latinIME).parseLayout()
        val symbolsKeys = symbolsRows.map { row -> row.filterNot { it.isSpacer } }
        assertEquals(4, symbolsRows.size) // 3 symbol rows + the functional bottom row
        assertEquals("1", symbolsKeys[0][0].mLabel)
        assertEquals("0", symbolsKeys[0][9].mLabel)
    }

    @Test fun numberRowSettingStillAddsRowForOtherLanguages() {
        val settings = settingsValues(numberRow = true, numberRowInSymbols = true)
        val englishSubtype = RichInputMethodSubtype.get(
            SubtypeSettings.getResourceSubtypesForLocale("en-US".constructLocale())
                .first { it.mainLayoutNameOrQwerty() == "qwerty" }
        )
        val rows = KeyboardParser(keyboardParams(KeyboardElement.ALPHABET, englishSubtype, settings), latinIME).parseLayout()
        assertEquals(5, rows.size) // 3 letter rows + number row + functional bottom row
        assertEquals("1", rows[0].first { !it.isSpacer }.mLabel)
    }
}
