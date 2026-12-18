// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.keyboard.KeyboardTheme.Companion.STYLE_HOLO
import helium314.keyboard.keyboard.KeyboardTheme.Companion.STYLE_MATERIAL
import helium314.keyboard.keyboard.KeyboardTheme.Companion.STYLE_ROUNDED
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_BLACK
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_DARK
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Colors
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.brighten
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.SettingsActivity
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowInputMethodManager2::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemeStripBackgroundTest {
    private companion object {
        val STYLES = listOf(STYLE_HOLO, STYLE_MATERIAL, STYLE_ROUNDED)
        val BORDER_SETTINGS = listOf(false, true)
    }

    private val latinIME = Robolectric.setupService(LatinIME::class.java)

    @After fun resetPrefs() {
        latinIME.prefs().edit { clear() }
    }

    @Test fun blackThemeStripMatchesKeyboardBackgroundInEveryStyleAndBorderSetting() {
        for (style in STYLES) {
            for (borders in BORDER_SETTINGS) {
                useTheme(THEME_BLACK, style, borders)
                val colors = Settings.getValues().mColors
                val background = colors.get(ColorType.MAIN_BACKGROUND)
                val label = "black theme, style $style, key borders $borders"
                assertEquals(background, colors.get(ColorType.STRIP_BACKGROUND), "$label: get() colour")
                assertEquals(background, stripDrawableNormalColor(colors, background), "$label: strip background")
            }
        }
    }

    @Test fun darkThemeStripIsUnchangedInEveryStyleAndBorderSetting() {
        for (style in STYLES) {
            for (borders in BORDER_SETTINGS) {
                useTheme(THEME_DARK, style, borders)
                val colors = Settings.getValues().mColors
                val background = colors.get(ColorType.MAIN_BACKGROUND)
                val adjustedBackground = brighten(background)
                val expectedGet = if (!borders && style == STYLE_MATERIAL) adjustedBackground else background
                val expectedStrip = if (borders) background else adjustedBackground
                val label = "dark theme, style $style, key borders $borders"
                assertEquals(expectedGet, colors.get(ColorType.STRIP_BACKGROUND), "$label: get() colour")
                assertEquals(expectedStrip, stripDrawableNormalColor(colors, background), "$label: strip background")
            }
        }
    }

    private fun useTheme(theme: String, style: String, borders: Boolean) {
        SettingsActivity.forceTheme = null
        SettingsActivity.forceNight = null
        latinIME.prefs().edit {
            putString(Settings.PREF_THEME_COLORS, theme)
            putString(Settings.PREF_THEME_COLORS_NIGHT, theme)
            putString(Settings.PREF_THEME_STYLE, style)
            putBoolean(Settings.PREF_THEME_KEY_BORDERS, borders)
        }
        val oldSettings = Settings.getValues()
        Settings.getInstance().loadSettings(latinIME, oldSettings.mLocale, oldSettings.mInputAttributes)
    }

    /**
     * Draws the strip background over the keyboard background, the way SuggestionStripView asks Colors
     * to, and reads its normal colour.
     */
    private fun stripDrawableNormalColor(colors: Colors, keyboardBackground: Int): Int {
        val view = View(latinIME)
        colors.setBackground(view, ColorType.STRIP_BACKGROUND)
        val size = 4
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(keyboardBackground)
        val background = requireNotNull(view.background)
        background.setBounds(0, 0, size, size)
        background.draw(canvas)
        return bitmap.getPixel(size / 2, size / 2)
    }
}
