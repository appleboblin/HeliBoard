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
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.core.graphics.ColorUtils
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
        const val HIGHLIGHT_ALPHA = 0x55
    }

    private val keyboardColors = Settings.getValues().mColors

    /** The reading box's syllables, as ranges in the text it draws. */
    private var syllableRanges: List<IntRange> = emptyList()

    /** True only while the panel is open, so a tap on a syllable selects it. */
    var takesSyllableTaps: Boolean = false
        private set

    /** Called with the syllable's index when a tap lands on it. */
    var onSyllableTapped: ((Int) -> Unit)? = null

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
    @JvmOverloads
    fun show(
        composing: String,
        convertedLength: Int,
        selectionStart: Int,
        selectionEnd: Int,
        obscured: Boolean,
        highlightedSyllable: IntRange? = null,
        syllables: List<IntRange> = emptyList(),
        syllablesTappable: Boolean = false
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
        syllableRanges = syllables.mapNotNull {
            displayRange(it, composing.length, caretVisible, caretAt)
        }
        takesSyllableTaps = syllablesTappable && syllableRanges.isNotEmpty()
        isClickable = takesSyllableTaps
        val highlight = highlightedSyllable?.let {
            displayRange(it, composing.length, caretVisible, caretAt)
        }
        if (highlight != null) {
            display.setSpan(
                BackgroundColorSpan(
                    ColorUtils.setAlphaComponent(
                        keyboardColors.get(ColorType.SUGGESTION_AUTO_CORRECT), HIGHLIGHT_ALPHA
                    )
                ),
                highlight.first, highlight.last + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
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

    /**
     * Maps a composing range to the text this view draws, after the caret has
     * been inserted before [caretAt] when it is visible.
     */
    private fun displayRange(
        range: IntRange,
        length: Int,
        caretVisible: Boolean,
        caretAt: Int
    ): IntRange? {
        val start = range.first.coerceIn(0, length)
        val end = (range.last + 1).coerceIn(0, length)
        if (start >= end) return null
        val displayStart = start + if (caretVisible && caretAt <= start) 1 else 0
        val displayEnd = end + if (caretVisible && caretAt < end) 1 else 0
        return displayStart until displayEnd
    }

    /**
     * The character offset nearest [x], from the text's own painted widths.
     * The box is one left-aligned line with no text scaling, so this is the
     * same geometry the text is drawn with.
     */
    private fun textOffsetAt(x: Float): Int {
        val value = text?.toString().orEmpty()
        if (value.isEmpty()) return 0
        val widths = FloatArray(value.length)
        paint.getTextWidths(value, widths)
        val measured = widths.sum()
        if (measured <= 0f) {
            // A font that cannot measure its text (Robolectric's does not):
            // split the drawn line evenly, so a tap still picks a character.
            val drawn = layout?.getLineWidth(0) ?: 0f
            if (drawn <= 0f) return 0
            return ((x / drawn) * value.length).toInt().coerceIn(0, value.length - 1)
        }
        var left = 0f
        for (index in widths.indices) {
            val right = left + widths[index]
            if (x < right) return index
            left = right
        }
        return value.length
    }

    /**
     * A tap on a syllable selects it for the panel's column. Outside the panel
     * this view takes no touches: the input view's touchable region does not
     * cover it while the panel is closed, so taps reach the app behind it.
     */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!takesSyllableTaps) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPressed = true
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                isPressed = false
                return true
            }
            MotionEvent.ACTION_UP -> {
                isPressed = false
                val offset = textOffsetAt(
                    (event.x - totalPaddingLeft + scrollX).coerceAtLeast(0f)
                )
                val index = syllableRanges.indexOfFirst {
                    offset in it.first..it.last
                }
                if (index >= 0) {
                    onSyllableTapped?.invoke(index)
                    performClick()
                }
                return true
            }
        }
        return true
    }

    fun hide() {
        syllableRanges = emptyList()
        takesSyllableTaps = false
        isClickable = false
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
