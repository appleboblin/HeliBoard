// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import kotlin.math.ceil
import kotlin.math.max

/** Tag the controller tests use to find the candidate panel among the input view's children. */
const val ZHUYIN_PANEL_TAG = "zhuyin_panel"

/**
 * The panel that takes the keys' place while a Zhuyin reading is open. It
 * draws the candidates the strip could not fit, one cell per word, in rows as
 * tall as the keyboard's. The strip stays above it; this view only draws what
 * it is given and reports taps.
 */
class ZhuyinPanelView(context: Context) : FrameLayout(context) {
    private companion object {
        /** Rows used before the keyboard tells the panel its height. */
        const val FALLBACK_ROWS = 4
        const val DIVIDER_ALPHA = 0x55
    }

    /** Called with the candidate's index in the session's list. */
    var onPick: ((Int) -> Unit)? = null

    private val colors = Settings.getValues().mColors
    private val dividerWidth = max(1, (resources.displayMetrics.density).toInt())

    private var words: List<String> = emptyList()
    private var startIndex = 0
    private var rowCount = 0
    private var rowHeight = 0
    private var topPadding = 0
    private var obscureInput = false

    init {
        tag = ZHUYIN_PANEL_TAG
        visibility = GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        colors.setBackground(this, ColorType.STRIP_BACKGROUND)
    }

    /**
     * Replaces the panel's contents. [rowCount] is the keyboard's number of key
     * rows, [rowHeight] a key row's height including its gap, and [topPadding]
     * the keyboard's padding above the first row. A zero [rowCount] falls back
     * to the rows the panel's own height holds.
     */
    fun update(
        words: List<String>,
        startIndex: Int,
        rowCount: Int,
        rowHeight: Int,
        topPadding: Int,
        obscureInput: Boolean
    ) {
        this.words = words
        this.startIndex = startIndex
        this.rowCount = rowCount
        this.rowHeight = rowHeight
        this.topPadding = topPadding
        this.obscureInput = obscureInput
        layoutCells()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutCells()
    }

    /**
     * Lays the cells out at the sizes given when they were added. They appear
     * during this view's first layout, so FrameLayout would otherwise place
     * them before any measuring pass, at zero size.
     */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            val params = child.layoutParams as LayoutParams
            val width = params.width.coerceAtLeast(0)
            val height = params.height.coerceAtLeast(0)
            child.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            )
            child.layout(
                params.leftMargin,
                params.topMargin,
                params.leftMargin + width,
                params.topMargin + height
            )
        }
    }

    private fun layoutCells() {
        removeAllViews()
        if (width <= 0 || height <= 0) return
        if (startIndex >= words.size) return
        val rows = rowsThatFit()
        if (rows <= 0) return

        val sample = TextView(context, null, R.attr.suggestionWordStyle)
        val paint = sample.paint
        val padding = sample.paddingLeft + sample.paddingRight
        val minWidth = sample.minWidth
        val widths = IntArray(words.size) { index ->
            max(minWidth, ceil(paint.measureText(words[index])).toInt() + padding)
        }
        val cells = ZhuyinPanelLayout.fit(
            widths, width, rows, startIndex, dividerWidth
        )

        var y = topPadding
        for (row in cells) {
            var x = 0
            row.forEachIndexed { position, cell ->
                if (position != 0) {
                    addDivider(x, y, dividerWidth, rowHeight)
                    x += dividerWidth
                }
                addCell(cell, x, y, rowHeight)
                x += cell.width
            }
            // A thin line under the row, as Gboard's grid has.
            addDivider(0, y + rowHeight - dividerWidth, width, dividerWidth)
            y += rowHeight
        }
    }

    private fun rowsThatFit(): Int {
        if (rowCount > 0) return rowCount
        if (rowHeight > 0) return ((height - topPadding) / rowHeight).coerceAtLeast(1)
        return FALLBACK_ROWS
    }

    private fun addCell(cell: ZhuyinPanelLayout.Cell, x: Int, y: Int, height: Int) {
        val word = words[cell.index]
        val view = TextView(context, null, R.attr.suggestionWordStyle).apply {
            text = word
            isSingleLine = true
            gravity = Gravity.CENTER
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(colors.get(ColorType.SUGGESTED_WORD))
            colors.setBackground(this, ColorType.STRIP_BACKGROUND)
            contentDescription = if (obscureInput) {
                context.getString(R.string.zhuyin_candidate)
            } else {
                word
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(
                    KeyCode.NOT_SPECIFIED, this, HapticEvent.KEY_PRESS
                )
                onPick?.invoke(cell.index)
            }
        }
        addView(view, layoutParams(cell.width, height, x, y))
    }

    private fun addDivider(x: Int, y: Int, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val view = View(context).apply {
            background = ColorDrawable(
                ColorUtils.setAlphaComponent(colors.get(ColorType.KEY_HINT_TEXT), DIVIDER_ALPHA)
            )
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(view, layoutParams(width, height, x, y))
    }

    private fun layoutParams(width: Int, height: Int, x: Int, y: Int) =
        LayoutParams(width, height, Gravity.TOP or Gravity.START).apply {
            leftMargin = x
            topMargin = y
        }
}
