// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.TextView
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import java.util.concurrent.CopyOnWriteArraySet

/** Tag the controller tests use to find the composition box among the input view's children. */
const val ZHUYIN_COMPOSITION_BOX_TAG = "zhuyin_composition_box"

/**
 * The line above the strip that shows the Zhuyin composition, as in Gboard.
 *
 * The field holds no composing text from step 2 on, so this view is the only
 * place the reading appears: the converted part (from partial picks) is bold
 * and in the typed-word colour, the remaining reading is in the suggestion
 * colour, and a caret sits where the session's selection is when it is not at
 * the end. It sits over the app, flush with the keyboard's top left corner;
 * the keyboard's height and insets do not change.
 */
class ZhuyinCompositionView(context: Context) : TextView(context) {
    private companion object {
        const val TEXT_SIZE_SP = 14f
        const val PADDING_HORIZONTAL_DP = 8
        const val PADDING_VERTICAL_DP = 2
        const val CARET = "|"
    }

    private val keyboardColors = Settings.getValues().mColors

    init {
        tag = ZHUYIN_COMPOSITION_BOX_TAG
        visibility = GONE
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT_SIZE_SP)
        val density = resources.displayMetrics.density
        setPadding(
            (PADDING_HORIZONTAL_DP * density).toInt(),
            (PADDING_VERTICAL_DP * density).toInt(),
            (PADDING_HORIZONTAL_DP * density).toInt(),
            (PADDING_VERTICAL_DP * density).toInt()
        )
        // Gboard's composition box has square corners.
        background = GradientDrawable().apply {
            setColor(keyboardColors.get(ColorType.STRIP_BACKGROUND))
        }
        setTextColor(keyboardColors.get(ColorType.SUGGESTED_WORD))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }

    /**
     * Shows [composing] with its first [convertedLength] characters styled as
     * converted text. The session's selection is drawn as a caret (or a
     * highlighted range) when it is not the end of the composition.
     *
     * In an [obscured] field (a password field where the system hides what is
     * typed) the description is neutral and the box is not a live region, so
     * TalkBack does not read the reading aloud.
     */
    fun show(
        composing: String,
        convertedLength: Int,
        selectionStart: Int,
        selectionEnd: Int,
        obscured: Boolean
    ) {
        if (composing.isEmpty()) {
            hide()
            return
        }
        val convertedEnd = convertedLength.coerceIn(0, composing.length)
        val start = selectionStart.coerceIn(0, composing.length)
        val end = selectionEnd.coerceIn(0, composing.length)
        val display = SpannableStringBuilder(composing)
        if (convertedEnd > 0) {
            display.setSpan(
                StyleSpan(Typeface.BOLD), 0, convertedEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            display.setSpan(
                ForegroundColorSpan(keyboardColors.get(ColorType.SUGGESTION_TYPED_WORD)),
                0, convertedEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        val caretAt = minOf(start, end)
        val caretVisible = minOf(start, end) != composing.length || maxOf(start, end) != composing.length
        if (caretVisible) {
            if (start == end) {
                display.insert(caretAt, CARET)
                display.setSpan(
                    ForegroundColorSpan(keyboardColors.get(ColorType.SUGGESTION_AUTO_CORRECT)),
                    caretAt, caretAt + CARET.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            } else {
                display.setSpan(
                    BackgroundColorSpan(keyboardColors.get(ColorType.SUGGESTION_VALID_WORD)),
                    caretAt, maxOf(start, end), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        setText(display, TextView.BufferType.SPANNABLE)
        if (obscured) {
            contentDescription = context.getString(R.string.zhuyin_composition_box_description_obscured)
            accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_NONE
        } else {
            contentDescription = context.getString(R.string.zhuyin_composition_box_description, composing)
            accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        }
        visibility = VISIBLE
    }

    fun hide() {
        if (visibility == GONE && text.isEmpty()) return
        text = ""
        contentDescription = null
        visibility = GONE
    }
}

/**
 * The controller's current composition, for the debug test field.
 *
 * The Compose test field is in the same process but outside the keyboard's
 * view hierarchy, so it reads the composition from here instead of from a
 * composing span in the field (which the field never has). The keyboard itself
 * does not use this: it draws [ZhuyinCompositionView].
 */
object ZhuyinCompositionState {
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    @Volatile
    var composition: String = ""
        private set

    fun setComposition(value: String) {
        if (composition == value) return
        composition = value
        listeners.forEach { it() }
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }
}
