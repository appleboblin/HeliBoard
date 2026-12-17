// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.english

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.keyboard.Key
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.InputPointers
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValues
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.model.QwertyTapBlend
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowInputMethodManager2::class])
class EnglishTapMappingTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val subtype = SubtypeSettings.getResourceSubtypesForLocale(Locale.US).first()

    @After fun resetPrefs() {
        latinIME.prefs().edit { clear() }
        SubtypeSettings.reloadEnabledSubtypes(latinIME)
    }

    private fun settingsValues(numberRow: Boolean): SettingsValues {
        val prefs = latinIME.prefs()
        SubtypeSettings.addEnabledSubtype(prefs, subtype)
        SubtypeSettings.setSelectedSubtype(prefs, subtype)
        prefs.edit().putBoolean(Settings.PREF_SHOW_NUMBER_ROW, numberRow).commit()
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        return SettingsValues(
            latinIME,
            prefs,
            latinIME.resources,
            InputAttributes(editorInfo, false, latinIME.packageName),
        )
    }

    private fun keyboard(
        width: Int,
        height: Int,
        numberRow: Boolean = false,
        element: KeyboardElement = KeyboardElement.ALPHABET,
    ): Keyboard {
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        val layoutSet = KeyboardLayoutSet.Builder(latinIME, editorInfo, settingsValues(numberRow))
            .setSubtype(RichInputMethodSubtype.get(subtype))
            .setKeyboardGeometry(width, height)
            .build()
        return layoutSet.getKeyboard(element)
    }

    private fun letterKey(keyboard: Keyboard, letter: Char, shifted: Boolean = false): Key {
        val key = assertNotNull(
            keyboard.getKey(if (shifted) letter.uppercaseChar().code else letter.code),
            "the keyboard has no key for $letter",
        )
        return key
    }

    private fun centre(key: Key): Pair<Int, Int> =
        (key.x + key.width / 2f).roundToInt() to (key.y + key.height / 2f).roundToInt()

    private fun pointers(vararg coordinates: Pair<Int, Int>): InputPointers =
        InputPointers(coordinates.size).apply {
            coordinates.forEach { (x, y) -> addPointer(x, y, 0, 0) }
        }

    @Test fun keyCentresMapToQwertyCentresOnTwoSizesAndWithNumberRow() {
        val layouts = listOf(
            Triple(720, 600, false),
            Triple(1080, 900, false),
            Triple(1080, 1080, true),
        )
        for ((width, height, numberRow) in layouts) {
            val keyboard = keyboard(width, height, numberRow)
            var previousTop = Int.MAX_VALUE
            val letterKeys = ArrayList<Key>()
            for (letter in 'a'..'z') {
                val key = letterKey(keyboard, letter)
                letterKeys += key
                val (cx, cy) = centre(key)
                val mapped = EnglishTapMapper.map(pointers(cx to cy), keyboard).single()
                assertTrue(
                    abs(mapped.x - QwertyTapBlend.centerX(letter)) <= 0.5f / key.width + 1e-4f,
                    "$letter at (${width}x$height, numberRow=$numberRow) mapped x ${mapped.x} " +
                        "instead of ${QwertyTapBlend.centerX(letter)}",
                )
                assertTrue(
                    abs(mapped.y - QwertyTapBlend.centerY(letter)) <= 0.5f / key.height + 1e-4f,
                    "$letter at (${width}x$height, numberRow=$numberRow) mapped y ${mapped.y} " +
                        "instead of ${QwertyTapBlend.centerY(letter)}",
                )
            }
            val firstRowTop = letterKeys.first { it.code == 'q'.code }.y
            if (numberRow) {
                val numberKey = assertNotNull(keyboard.getKey('1'.code))
                assertTrue(
                    numberKey.y < firstRowTop,
                    "the number row was not above the letters on ${width}x$height",
                )
            }
            assertTrue(keyboard.mId.numberRowEnabled == numberRow)
        }
    }

    @Test fun tapThirtiethOfAKeyRightOfFMapsToSameOffsetInModelLayout() {
        val keyboard = keyboard(1000, 800)
        val f = letterKey(keyboard, 'f')
        val centreX = f.x + f.width / 2f
        val centreY = f.y + f.height / 2f
        val tapX = (centreX + 0.3f * f.width).roundToInt()
        val tapY = (centreY - 0.2f * f.height).roundToInt()

        val mapped = EnglishTapMapper.map(pointers(tapX to tapY), keyboard).single()

        val expectedX = QwertyTapBlend.centerX('f') + (tapX - centreX) / f.width
        val expectedY = QwertyTapBlend.centerY('f') + (tapY - centreY) / f.height
        assertEquals(expectedX, mapped.x, 1e-5f)
        assertEquals(expectedY, mapped.y, 1e-5f)
        assertEquals(4.3f, mapped.x, 0.01f)
        assertEquals(1.3f, mapped.y, 0.01f)
    }

    @Test fun shiftedLetterKeysMapToLowercaseModelCentres() {
        val keyboard = keyboard(1000, 800, element = KeyboardElement.ALPHABET_MANUAL_SHIFTED)
        val key = letterKey(keyboard, 'f', shifted = true)
        val (cx, cy) = centre(key)

        val mapped = EnglishTapMapper.map(pointers(cx to cy), keyboard).single()

        assertEquals(QwertyTapBlend.centerX('f'), mapped.x, 0.5f / key.width + 1e-4f)
        assertEquals(QwertyTapBlend.centerY('f'), mapped.y, 0.5f / key.height + 1e-4f)
    }

    @Test fun nonLetterKeyEndsTheWord() {
        val keyboard = keyboard(1000, 800)
        val t = centre(letterKey(keyboard, 't'))
        val e = centre(letterKey(keyboard, 'e'))
        val space = centre(assertNotNull(keyboard.getKey(Constants.CODE_SPACE)))
        val h = centre(letterKey(keyboard, 'h'))

        val mapped = EnglishTapMapper.map(pointers(t, e, space, h), keyboard)

        assertEquals(2, mapped.size)
        assertEquals(QwertyTapBlend.centerX('t'), mapped[0].x, 0.02f)
        assertEquals(QwertyTapBlend.centerX('e'), mapped[1].x, 0.02f)
    }

    @Test fun atMost24TapsAreKept() {
        val keyboard = keyboard(1000, 800)
        val (cx, cy) = centre(letterKey(keyboard, 'a'))
        val coordinates = Array(30) { cx to cy }

        val mapped = EnglishTapMapper.map(pointers(*coordinates), keyboard)

        assertEquals(24, mapped.size)
        assertTrue(mapped.all { abs(it.x - QwertyTapBlend.centerX('a')) < 0.02f })
    }

    @Test fun missingKeyboardGivesNoTaps() {
        assertTrue(EnglishTapMapper.map(pointers(10 to 20), null).isEmpty())
    }
}
