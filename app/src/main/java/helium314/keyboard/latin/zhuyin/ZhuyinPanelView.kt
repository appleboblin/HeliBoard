// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.internal.KeyboardIconsSet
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
 * The panel that takes the keys' place while a Zhuyin reading is open, then
 * while its committed word has next words. It draws one page of the entries
 * the strip could not fit, one cell per word, in rows as tall as the keyboard's,
 * with a column of paging, Backspace and Enter keys on the right. The strip
 * stays above it; this view only draws what it is given and reports taps.
 */
class ZhuyinPanelView(context: Context) : FrameLayout(context) {
    /** Everything the controller hands the panel for one draw. */
    data class Content(
        val words: List<String>,
        val startIndex: Int,
        val page: Int,
        val rowCount: Int,
        val rowHeight: Int,
        val topPadding: Int,
        val columnWidth: Int,
        val enterLabel: String?,
        val enterIconName: String?,
        val enterDescription: String,
        val obscureInput: Boolean
    )

    private companion object {
        /** Rows used before the keyboard tells the panel its height. */
        const val FALLBACK_ROWS = 4
        const val DIVIDER_ALPHA = 0x55
        const val ACTION_COUNT = 4
        const val DISABLED_IMAGE_ALPHA = 0x61
    }

    /** Called with the entry's index in the session's candidates or next words. */
    var onPick: ((Int) -> Unit)? = null

    /** Called with the repeat count: 0 for the press, then 1, 2, ... while held. */
    var onBackspace: ((Int) -> Unit)? = null
    var onEnter: (() -> Unit)? = null
    var onPageUp: (() -> Unit)? = null
    var onPageDown: (() -> Unit)? = null

    private val colors = Settings.getValues().mColors
    private val dividerWidth = max(1, (resources.displayMetrics.density).toInt())
    private val repeatHandler = Handler(Looper.getMainLooper())
    private val repeatStartTimeout: Int
    private val repeatInterval: Int

    private var content: Content? = null
    private var repeatingBackspace = false
    private var repeatCount = 0
    private val repeatTick = object : Runnable {
        override fun run() {
            if (!repeatingBackspace) return
            repeatBackspace()
            if (repeatingBackspace) {
                repeatHandler.postDelayed(this, repeatInterval.toLong())
            }
        }
    }

    init {
        tag = ZHUYIN_PANEL_TAG
        visibility = GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        colors.setBackground(this, ColorType.STRIP_BACKGROUND)
        val attrs = context.obtainStyledAttributes(
            intArrayOf(R.attr.keyRepeatStartTimeout, R.attr.keyRepeatInterval)
        )
        repeatStartTimeout = attrs.getInt(0, 400)
        repeatInterval = attrs.getInt(1, 50)
        attrs.recycle()
    }

    /**
     * Replaces the panel's contents and draws [Content.page], or the last page
     * when that one no longer exists. Returns the page actually drawn, so the
     * controller can keep its page in step with the measured layout.
     */
    fun update(content: Content): Int {
        this.content = content
        return layoutCells()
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

    override fun onDetachedFromWindow() {
        stopRepeating()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) stopRepeating()
    }

    /**
     * A rebuild during a held Backspace replaces its button, so the lift may
     * only reach the panel. Any lift or cancel ends the repeat.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        ) {
            stopRepeating()
        }
        return super.dispatchTouchEvent(event)
    }

    /** One repeat tick, as the timer would send it. */
    private fun repeatBackspace() {
        repeatCount++
        onBackspace?.invoke(repeatCount)
    }

    private fun layoutCells(): Int {
        removeAllViews()
        val state = content ?: return 0
        if (width <= 0 || height <= 0) return state.page
        if (state.startIndex >= state.words.size) return state.page
        val rows = rowsThatFit()
        if (rows <= 0) return state.page

        val columnWidth = state.columnWidth.coerceIn(0, (width - 1).coerceAtLeast(0))
        val wordWidth = (width - columnWidth - if (columnWidth > 0) dividerWidth else 0)
            .coerceAtLeast(1)
        val sample = TextView(context, null, R.attr.suggestionWordStyle)
        val paint = sample.paint
        val padding = sample.paddingLeft + sample.paddingRight
        val minWidth = sample.minWidth
        val widths = IntArray(state.words.size) { index ->
            max(minWidth, ceil(paint.measureText(state.words[index])).toInt() + padding)
        }

        var page = 0
        var pageStart = state.startIndex
        var cells = ZhuyinPanelLayout.fit(widths, wordWidth, rows, pageStart, dividerWidth)
        while (page < state.page && cells.isNotEmpty()) {
            val next = cells.last().last().index + 1
            if (next >= state.words.size) break
            pageStart = next
            cells = ZhuyinPanelLayout.fit(widths, wordWidth, rows, pageStart, dividerWidth)
            page++
        }
        if (cells.isEmpty()) return page

        var y = state.topPadding
        for (row in cells) {
            var x = 0
            row.forEachIndexed { position, cell ->
                if (position != 0) {
                    addDivider(x, y, dividerWidth, state.rowHeight)
                    x += dividerWidth
                }
                addCell(state, cell, x, y, state.rowHeight)
                x += cell.width
            }
            // A thin line under the row, as Gboard's grid has.
            addDivider(0, y + state.rowHeight - dividerWidth, wordWidth, dividerWidth)
            y += state.rowHeight
        }

        if (columnWidth > 0) {
            // The column keeps the keyboard's full height even when the last
            // page has fewer rows, so its keys never shrink.
            val columnHeight = if (state.rowCount > 0 && state.rowHeight > 0) {
                state.rowCount * state.rowHeight
            } else {
                (height - state.topPadding).coerceAtLeast(state.rowHeight)
            }
            addDivider(wordWidth, state.topPadding, dividerWidth, columnHeight)
            val hasPrevious = page > 0
            val hasNext = cells.last().last().index + 1 < state.words.size
            addActionColumn(
                state, wordWidth + dividerWidth, columnHeight, columnWidth, hasPrevious, hasNext
            )
        }
        return page
    }

    private fun rowsThatFit(): Int {
        val state = content ?: return FALLBACK_ROWS
        if (state.rowCount > 0) return state.rowCount
        if (state.rowHeight > 0) {
            return ((height - state.topPadding) / state.rowHeight).coerceAtLeast(1)
        }
        return FALLBACK_ROWS
    }

    private fun addCell(state: Content, cell: ZhuyinPanelLayout.Cell, x: Int, y: Int, height: Int) {
        val word = state.words[cell.index]
        val view = TextView(context, null, R.attr.suggestionWordStyle).apply {
            text = word
            isSingleLine = true
            gravity = Gravity.CENTER
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(colors.get(ColorType.SUGGESTED_WORD))
            colors.setBackground(this, ColorType.STRIP_BACKGROUND)
            contentDescription = if (state.obscureInput) {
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

    private fun addActionColumn(
        state: Content,
        x: Int,
        columnHeight: Int,
        columnWidth: Int,
        hasPrevious: Boolean,
        hasNext: Boolean
    ) {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            colors.setBackground(this, ColorType.STRIP_BACKGROUND)
        }
        val segment = columnHeight / ACTION_COUNT
        val lastSegment = columnHeight - segment * (ACTION_COUNT - 1)
        for (index in 0 until ACTION_COUNT) {
            val height = if (index == ACTION_COUNT - 1) lastSegment else segment - dividerWidth
            val button = when (index) {
                0 -> pageButton(
                    KeyboardIconsSet.NAME_TOOLBAR_KEY, -90f, hasPrevious,
                    context.getString(R.string.zhuyin_previous_page)
                ) { onPageUp?.invoke() }
                1 -> pageButton(
                    KeyboardIconsSet.NAME_TOOLBAR_KEY, 90f, hasNext,
                    context.getString(R.string.zhuyin_next_page)
                ) { onPageDown?.invoke() }
                2 -> backspaceButton()
                else -> enterButton(state)
            }
            column.addView(
                button,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    height.coerceAtLeast(0)
                )
            )
            if (index < ACTION_COUNT - 1) {
                column.addView(
                    View(context).apply {
                        background = ColorDrawable(
                            ColorUtils.setAlphaComponent(
                                colors.get(ColorType.KEY_HINT_TEXT), DIVIDER_ALPHA
                            )
                        )
                        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dividerWidth)
                )
            }
        }
        addView(column, layoutParams(columnWidth, columnHeight, x, state.topPadding))
    }

    private fun pageButton(
        iconName: String,
        rotation: Float,
        enabled: Boolean,
        description: String,
        onClick: () -> Unit
    ): View = styleActionButton(
        ImageButton(context, null, R.attr.suggestionWordStyle).apply {
            setImageDrawable(KeyboardIconsSet.instance.getNewDrawable(iconName, context))
            this.rotation = rotation
            imageAlpha = if (enabled) 255 else DISABLED_IMAGE_ALPHA
            colors.setColor(this, ColorType.KEY_HINT_TEXT)
        },
        description,
        enabled
    ) {
        AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(
            KeyCode.NOT_SPECIFIED, this, HapticEvent.KEY_PRESS
        )
        onClick()
    }

    private fun backspaceButton(): View {
        val button = ImageButton(context, null, R.attr.suggestionWordStyle).apply {
            setImageDrawable(
                KeyboardIconsSet.instance.getNewDrawable(KeyboardIconsSet.NAME_DELETE_KEY, context)
            )
            colors.setColor(this, ColorType.KEY_HINT_TEXT)
        }
        return styleActionButton(button, deleteDescription(), true) {
            onBackspace?.invoke(0)
        }.apply {
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        view.isPressed = true
                        startRepeating()
                        true
                    }
                    MotionEvent.ACTION_UP,
                    MotionEvent.ACTION_CANCEL -> {
                        view.isPressed = false
                        stopRepeating()
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun enterButton(state: Content): View {
        if (state.enterIconName != null) {
            val button = ImageButton(context, null, R.attr.suggestionWordStyle).apply {
                setImageDrawable(
                    KeyboardIconsSet.instance.getNewDrawable(state.enterIconName, context)
                )
                colors.setColor(this, ColorType.KEY_HINT_TEXT)
            }
            return styleActionButton(button, state.enterDescription, true) {
                onEnter?.invoke()
            }
        }
        val label = TextView(context, null, R.attr.suggestionWordStyle).apply {
            text = state.enterLabel ?: context.getString(R.string.label_enter_key)
            isSingleLine = true
            gravity = Gravity.CENTER
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(colors.get(ColorType.SUGGESTED_WORD))
        }
        return styleActionButton(label, state.enterDescription, true) {
            onEnter?.invoke()
        }
    }

    private fun styleActionButton(
        button: View,
        description: String,
        enabled: Boolean,
        onClick: () -> Unit
    ): View {
        button.contentDescription = description
        button.isEnabled = enabled
        button.isClickable = true
        button.isFocusable = true
        colors.setBackground(button, ColorType.STRIP_BACKGROUND)
        button.setOnClickListener { onClick() }
        return button
    }

    private fun deleteDescription(): String =
        context.getString(R.string.spoken_description_delete)

    private fun startRepeating() {
        stopRepeating()
        repeatingBackspace = true
        repeatCount = 0
        onBackspace?.invoke(0)
        repeatHandler.postDelayed(repeatTick, repeatStartTimeout.toLong())
    }

    private fun stopRepeating() {
        repeatingBackspace = false
        repeatHandler.removeCallbacks(repeatTick)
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
