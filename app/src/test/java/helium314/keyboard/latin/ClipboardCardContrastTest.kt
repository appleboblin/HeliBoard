// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_BLACK
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_BLUE_GRAY
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_BROWN
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_CHOCOLATE
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_CLOUDY
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_DARK
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_DARKER
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_DYNAMIC
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_FOREST
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_HOLO_WHITE
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_INDIGO
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_LIGHT
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_OCEAN
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_PINK
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_SAND
import helium314.keyboard.keyboard.KeyboardTheme.Companion.THEME_VIOLETTE
import helium314.keyboard.keyboard.clipboard.ClipboardAdapter
import helium314.keyboard.keyboard.clipboard.ClipboardLayoutParams
import helium314.keyboard.keyboard.clipboard.OnKeyEventListener
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.SettingsActivity
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowInputMethodManager2::class])
class ClipboardCardContrastTest {
    private companion object {
        const val MIN_TEXT_CONTRAST = 4.5
        const val MIN_PIN_CONTRAST = 3.0
        const val MIN_PANEL_CONTRAST = 1.2

        val BUILT_IN_THEMES = listOf(
            THEME_LIGHT,
            THEME_DARK,
            THEME_HOLO_WHITE,
            THEME_DARKER,
            THEME_BLACK,
            THEME_DYNAMIC,
            THEME_BLUE_GRAY,
            THEME_BROWN,
            THEME_CHOCOLATE,
            THEME_CLOUDY,
            THEME_FOREST,
            THEME_INDIGO,
            THEME_OCEAN,
            THEME_PINK,
            THEME_SAND,
            THEME_VIOLETTE
        )
    }

    private val latinIME = Robolectric.setupService(LatinIME::class.java)

    @After fun resetPrefs() {
        latinIME.prefs().edit { clear() }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun everyBuiltInThemeKeepsClipTextAndPinReadableOnItsCard() {
        val failures = mutableListOf<String>()
        for (theme in BUILT_IN_THEMES) {
            for (borders in listOf(false, true)) {
                useTheme(theme, borders)
                val colors = Settings.getValues().mColors
                val card = cardBackgroundColor()
                val panel = colors.get(ColorType.MAIN_BACKGROUND)
                val text = colors.get(ColorType.KEY_TEXT)
                val pin = colors.get(ColorType.CLIPBOARD_PIN)
                val textContrast = ColorUtils.calculateContrast(text, card)
                val pinContrast = ColorUtils.calculateContrast(pin, card)
                val panelContrast = ColorUtils.calculateContrast(card, panel)
                val label = "$theme (key borders $borders)"
                if (textContrast < MIN_TEXT_CONTRAST) {
                    failures += "$label: text ${hex(text)} on card ${hex(card)} is ${"%.2f".format(textContrast)}:1"
                }
                if (pinContrast < MIN_PIN_CONTRAST) {
                    failures += "$label: pin ${hex(pin)} on card ${hex(card)} is ${"%.2f".format(pinContrast)}:1"
                }
                if (panelContrast < MIN_PANEL_CONTRAST) {
                    failures += "$label: card ${hex(card)} on panel ${hex(panel)} is ${"%.2f".format(panelContrast)}:1"
                }
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun useTheme(theme: String, borders: Boolean) {
        SettingsActivity.forceTheme = null
        SettingsActivity.forceNight = null
        latinIME.prefs().edit {
            putString(Settings.PREF_THEME_COLORS, theme)
            putString(Settings.PREF_THEME_COLORS_NIGHT, theme)
            putBoolean(Settings.PREF_THEME_KEY_BORDERS, borders)
        }
        val oldSettings = Settings.getValues()
        Settings.getInstance().loadSettings(latinIME, oldSettings.mLocale, oldSettings.mInputAttributes)
    }

    /** Draws the card background the adapter actually uses and reads its normal-state colour. */
    private fun cardBackgroundColor(): Int {
        val adapter = ClipboardAdapter(
            ClipboardLayoutParams(latinIME),
            object : OnKeyEventListener {
                override fun onKeyDown(clipId: Long) {}
                override fun onKeyUp(clipId: Long) {}
            }
        )
        val parent = RecyclerView(latinIME).apply { layoutManager = LinearLayoutManager(latinIME) }
        val holder = adapter.onCreateViewHolder(parent, 0)
        val background = requireNotNull(holder.itemView.background)
        background.state = intArrayOf()
        val size = 100
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        background.setBounds(0, 0, size, size)
        background.draw(Canvas(bitmap))
        return bitmap.getPixel(size / 2, size / 2)
    }

    private fun hex(color: Int) = "#%06X".format(color and 0xFFFFFF)
}
