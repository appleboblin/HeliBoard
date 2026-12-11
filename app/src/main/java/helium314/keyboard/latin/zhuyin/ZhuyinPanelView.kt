// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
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

/** Tag the tests use to find the panel's left column. */
const val ZHUYIN_PANEL_COLUMN_TAG = "zhuyin_panel_column"

/** What a left-column entry does, so the panel can name it for TalkBack. */
enum class ZhuyinColumnKind { READING, SINGLE_CHARACTERS, PUNCTUATION }

/** One entry of the panel's left column: a reading, 單字, or next-word punctuation. */
data class ZhuyinColumnEntry(
    val text: String,
    val kind: ZhuyinColumnKind,
    val selected: Boolean = false
)

/**
 * The panel that takes the keys' place while a Zhuyin reading is open, then
 * while its committed word has next words. It draws one page of the entries
 * the strip could not fit, one cell per word, in rows as tall as the keyboard's,
 * with the left column of readings or punctuation and the right column of
 * paging, Backspace and Enter keys. The strip stays above it; this view only
 * draws what it is given and reports taps.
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
        val obscureInput: Boolean,
        val columnEntries: List<ZhuyinColumnEntry> = emptyList()
    )

    private companion object {
        /** Rows used before the keyboard tells the panel its height. */
        const val FALLBACK_ROWS = 4
        const val DIVIDER_ALPHA = 0x55
        const val ACTION_COUNT = 4
        const val DISABLED_IMAGE_ALPHA = 0x61

        /** The least contrast the chosen left-column entry needs to be read. */
        const val MIN_CHOSEN_ENTRY_CONTRAST = 4.5

        /** Steps the chosen entry's colour moves toward the plain text colour. */
        const val CONTRAST_BLEND_STEPS = 100
    }

    /** Called with the entry's index in the session's candidates or next words. */
    var onPick: ((Int) -> Unit)? = null

    /** Called with the repeat count: 0 for the press, then 1, 2, ... while held. */
    var onBackspace: ((Int) -> Unit)? = null
    var onEnter: (() -> Unit)? = null
    var onPageUp: (() -> Unit)? = null
    var onPageDown: (() -> Unit)? = null

    /** Called with the left column entry's index. */
    var onColumnPick: ((Int) -> Unit)? = null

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
        val rows = rowsThatFit()
        if (rows <= 0) return state.page

        val sample = TextView(context, null, R.attr.suggestionWordStyle)
        val paint = sample.paint
        val padding = sample.paddingLeft + sample.paddingRight
        val minWidth = sample.minWidth
        val leftWidth = leftColumnWidth(state, paint, padding, minWidth)
        val leftEnd = if (leftWidth > 0) leftWidth + dividerWidth else 0
        val rightWidth = state.columnWidth.coerceIn(0, (width - 1).coerceAtLeast(0))
        val rightEnd = if (rightWidth > 0) rightWidth + dividerWidth else 0
        val wordWidth = (width - leftEnd - rightEnd).coerceAtLeast(1)
        val widths = IntArray(state.words.size) { index ->
            max(minWidth, ceil(paint.measureText(state.words[index])).toInt() + padding)
        }

        var page = 0
        var pageStart = state.startIndex
        var cells = if (pageStart < state.words.size) {
            ZhuyinPanelLayout.fit(widths, wordWidth, rows, pageStart, dividerWidth)
        } else {
            emptyList()
        }
        while (page < state.page && cells.isNotEmpty()) {
            val next = cells.last().last().index + 1
            if (next >= state.words.size) break
            pageStart = next
            cells = ZhuyinPanelLayout.fit(widths, wordWidth, rows, pageStart, dividerWidth)
            page++
        }
        // The left column can stay open after its candidates fit in the strip,
        // so an empty grid still draws the column and the action keys.
        if (cells.isEmpty() && state.columnEntries.isEmpty()) return page

        // The columns keep the keyboard's full height even when the last page
        // has fewer rows, so their entries never shrink.
        val columnHeight = if (state.rowCount > 0 && state.rowHeight > 0) {
            state.rowCount * state.rowHeight
        } else {
            (height - state.topPadding).coerceAtLeast(state.rowHeight)
        }
        if (leftWidth > 0) {
            addDivider(leftWidth, state.topPadding, dividerWidth, columnHeight)
            addColumnEntries(state, 0, state.topPadding, leftWidth, columnHeight)
        }

        var y = state.topPadding
        for (row in cells) {
            var x = leftEnd
            row.forEachIndexed { position, cell ->
                if (position != 0) {
                    addDivider(x, y, dividerWidth, state.rowHeight)
                    x += dividerWidth
                }
                addCell(state, cell, x, y, state.rowHeight)
                x += cell.width
            }
            // A thin line under the row, as Gboard's grid has.
            addDivider(leftEnd, y + state.rowHeight - dividerWidth, wordWidth, dividerWidth)
            y += state.rowHeight
        }

        if (rightWidth > 0) {
            val rightX = leftEnd + wordWidth + dividerWidth
            addDivider(rightX - dividerWidth, state.topPadding, dividerWidth, columnHeight)
            val hasPrevious = page > 0
            val last = cells.lastOrNull()?.lastOrNull()
            val hasNext = last != null && last.index + 1 < state.words.size
            addActionColumn(
                state, rightX, columnHeight, rightWidth, hasPrevious, hasNext
            )
        }
        return page
    }

    /** The left column is at least a key wide, and as wide as its longest entry needs. */
    private fun leftColumnWidth(
        state: Content,
        paint: android.graphics.Paint,
        padding: Int,
        minWidth: Int
    ): Int {
        if (state.columnEntries.isEmpty()) return 0
        var width = state.columnWidth
        for (entry in state.columnEntries) {
            width = max(
                width,
                max(minWidth, ceil(paint.measureText(entry.text)).toInt() + padding)
            )
        }
        return width.coerceIn(0, (this.width - 1).coerceAtLeast(0))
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
            // The cell keeps the strip's look until pressed, then shows the
            // key background in the theme's pressed state, as a key does.
            val stripBackground = checkNotNull(background)
            val contentPadding = intArrayOf(paddingLeft, paddingTop, paddingRight, paddingBottom)
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), keyBackground())
                addState(intArrayOf(), stripBackground)
            }
            // The key background can carry different padding; keep the strip's.
            setPadding(
                contentPadding[0], contentPadding[1], contentPadding[2], contentPadding[3]
            )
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

    /**
     * The theme's key background drawable, selected the way the keyboard view
     * selects it, so its pressed state draws the same thing as a pressed key.
     */
    private fun keyBackground(): Drawable {
        val attrs = context.obtainStyledAttributes(
            null,
            R.styleable.KeyboardView,
            R.attr.keyboardViewStyle,
            R.style.KeyboardView
        )
        return try {
            colors.selectAndColorDrawable(attrs, ColorType.KEY_BACKGROUND)
        } finally {
            attrs.recycle()
        }
    }

    /**
     * The colour the chosen left-column entry is drawn in: the theme's accent,
     * or the nearest blend of the accent and the plain text colour that reaches
     * [MIN_CHOSEN_ENTRY_CONTRAST] on the strip. The accent is a fill colour on
     * many themes, so as text on the strip it can be nearly invisible; blending
     * only as far as the threshold keeps as much of its hue as possible. An
     * accent that already reads well is returned unchanged.
     */
    private fun chosenEntryColor(): Int {
        val accent = colors.get(ColorType.EMOJI_CATEGORY_SELECTED)
        val textColor = colors.get(ColorType.SUGGESTED_WORD)
        // The strip can be translucent, so judge it over the keyboard's background.
        val strip = ColorUtils.setAlphaComponent(
            ColorUtils.compositeColors(
                colors.get(ColorType.STRIP_BACKGROUND),
                colors.get(ColorType.MAIN_BACKGROUND)
            ),
            0xFF
        )
        if (ColorUtils.calculateContrast(accent, strip) >= MIN_CHOSEN_ENTRY_CONTRAST) {
            return accent
        }
        for (step in 1..CONTRAST_BLEND_STEPS) {
            val blended = ColorUtils.blendARGB(
                accent, textColor, step / CONTRAST_BLEND_STEPS.toFloat()
            )
            if (ColorUtils.calculateContrast(blended, strip) >= MIN_CHOSEN_ENTRY_CONTRAST) {
                return blended
            }
        }
        // The plain text colour is no better than this theme gets.
        return textColor
    }

    private fun addColumnEntries(
        state: Content,
        x: Int,
        y: Int,
        width: Int,
        height: Int
    ) {
        val entries = state.columnEntries
        val column = LinearLayout(context).apply {
            tag = ZHUYIN_PANEL_COLUMN_TAG
            orientation = LinearLayout.VERTICAL
            colors.setBackground(this, ColorType.STRIP_BACKGROUND)
        }
        val segment = height / entries.size
        val lastSegment = height - segment * (entries.size - 1)
        val chosenColor = chosenEntryColor()
        for (index in entries.indices) {
            val entry = entries[index]
            val entryHeight = if (index == entries.lastIndex) lastSegment else segment - dividerWidth
            // The chosen entry is in the theme's accent colour, moved toward the
            // plain suggestion colour when the accent alone cannot be read on the
            // strip. Every other entry keeps the plain suggestion colour, whether
            // or not something is chosen. No entry uses the hint colour, which
            // some themes make the same as the text.
            val textColor = if (entry.selected) {
                chosenColor
            } else {
                colors.get(ColorType.SUGGESTED_WORD)
            }
            val view = TextView(context, null, R.attr.suggestionWordStyle).apply {
                text = entry.text
                isSingleLine = true
                gravity = Gravity.CENTER
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(textColor)
                colors.setBackground(this, ColorType.STRIP_BACKGROUND)
                contentDescription = when (entry.kind) {
                    ZhuyinColumnKind.READING -> if (state.obscureInput) {
                        context.getString(R.string.zhuyin_alternative_reading)
                    } else {
                        entry.text
                    }
                    ZhuyinColumnKind.SINGLE_CHARACTERS ->
                        context.getString(R.string.zhuyin_single_characters)
                    ZhuyinColumnKind.PUNCTUATION -> entry.text
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(
                        KeyCode.NOT_SPECIFIED, this, HapticEvent.KEY_PRESS
                    )
                    onColumnPick?.invoke(index)
                }
            }
            column.addView(
                view,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    entryHeight.coerceAtLeast(0)
                )
            )
            if (index < entries.lastIndex) {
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
        addView(column, layoutParams(width, height, x, y))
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
