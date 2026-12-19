// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.keyboard.clipboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.os.Build
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.View.MeasureSpec
import android.view.inputmethod.EditorInfo
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardActionListener
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardTypeface
import helium314.keyboard.keyboard.MainKeyboardView
import helium314.keyboard.keyboard.PointerTracker
import helium314.keyboard.keyboard.internal.KeyDrawParams
import helium314.keyboard.keyboard.internal.KeyVisualAttributes
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.ClipboardHistoryManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.ToolbarKey
import helium314.keyboard.latin.utils.createToolbarKey
import helium314.keyboard.latin.utils.getEnabledClipboardToolbarKeys
import helium314.keyboard.latin.utils.onClickToolbarKey
import helium314.keyboard.latin.utils.onLongClickToolbarKey
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.setToolbarButtonsActivatedStateOnPrefChange

@SuppressLint("CustomViewStyleable")
class ClipboardHistoryView @JvmOverloads constructor(
        context: Context,
        attrs: AttributeSet?,
        defStyle: Int = R.attr.clipboardHistoryViewStyle
) : LinearLayout(context, attrs, defStyle), View.OnClickListener,
    ClipboardDao.Listener, OnKeyEventListener,
    View.OnLongClickListener, SharedPreferences.OnSharedPreferenceChangeListener {

    private val clipboardLayoutParams = ClipboardLayoutParams(context)
    private val pinIconId: Int

    private lateinit var clipboardRecyclerView: ClipboardHistoryRecyclerView
    private lateinit var placeholderView: TextView
    private lateinit var clipboardHeader: View
    private lateinit var clipboardSelectHeader: View
    private lateinit var clipboardToolbarScroll: HorizontalScrollView
    private lateinit var clipboardToolbarRow: LinearLayout
    private lateinit var headerBackButton: ImageButton
    private lateinit var headerHistorySwitch: Switch
    private lateinit var headerEditButton: ImageButton
    private lateinit var headerMoreButton: ImageButton
    private lateinit var selectExitButton: ImageButton
    private lateinit var selectCountText: TextView
    private lateinit var selectPinButton: ImageButton
    private lateinit var selectDeleteButton: ImageButton
    private val toolbarKeys = mutableListOf<ImageButton>()
    private lateinit var clipboardAdapter: ClipboardAdapter
    private var toolbarRowVisible = false
    private var suppressHistorySwitch = false
    private var suppressSelectionAnnouncement = false
    private var lastAnnouncedSelectCount = 0
    private var emptyPlaceholderText: CharSequence = ""

    lateinit var keyboardActionListener: KeyboardActionListener
    private lateinit var clipboardHistoryManager: ClipboardHistoryManager
    var onClipEditRequested: ((Long, String) -> Unit)? = null

    init {
        val clipboardViewAttr = context.obtainStyledAttributes(attrs,
                R.styleable.ClipboardHistoryView, defStyle, R.style.ClipboardHistoryView)
        pinIconId = clipboardViewAttr.getResourceId(R.styleable.ClipboardHistoryView_iconPinnedClip, 0)
        clipboardViewAttr.recycle()
        fitsSystemWindows = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val res = context.resources
        // The main keyboard expands to the entire this {@link KeyboardView}.
        val width = ResourceUtils.getKeyboardWidth(context, Settings.getValues()) + paddingLeft + paddingRight
        // Keep the old strip height in the total so the taller clipboard header takes its extra
        // height from the clip list instead of making the panel (and keyboard) taller.
        val rowHeight = res.getDimensionPixelSize(R.dimen.config_suggestions_strip_height)
        val contentHeight = ResourceUtils.getSecondaryKeyboardHeight(res, Settings.getValues()) + rowHeight
        val height = contentHeight + paddingTop + paddingBottom
        updateLayoutHeights(contentHeight, rowHeight)
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
        )
        setMeasuredDimension(width, height)
    }

    private fun updateLayoutHeights(contentHeight: Int, stripHeight: Int) {
        val headerContainer = findViewById<View>(R.id.clipboard_header_container) ?: return
        val headerParams = headerContainer.layoutParams ?: return
        val fullHeaderHeight = context.resources.getDimensionPixelSize(R.dimen.config_clipboard_header_height)
        val toolbar = findViewById<View>(R.id.clipboard_toolbar_scroll)
        val toolbarVisible = toolbar?.visibility == View.VISIBLE
        val toolbarDesiredHeight = if (toolbarVisible) stripHeight else 0
        val bottomRow = findViewById<MainKeyboardView>(R.id.bottom_row_keyboard)
        val bottomRowHeight = if (bottomRow?.visibility == View.GONE) 0
            else bottomRow?.keyboard?.let { it.mOccupiedHeight + bottomRow.paddingTop + bottomRow.paddingBottom } ?: 0
        // The bottom row stays whole and the clip list takes what is left, down to 0. If the
        // full header would leave no room for the clip list, shrink the header back to the
        // suggestion-strip height. If even that is too tall for the panel (for example with
        // hidden toolbars on a very short keyboard), shrink the header and editing row further
        // instead of pushing the bottom row out of the panel.
        val availableForRows = (contentHeight - bottomRowHeight).coerceAtLeast(0)
        val desiredHeaderHeight = if (contentHeight > fullHeaderHeight + toolbarDesiredHeight + bottomRowHeight)
            fullHeaderHeight else minOf(stripHeight, fullHeaderHeight)
        val headerHeight = desiredHeaderHeight.coerceAtMost(availableForRows)
        if (headerParams.height != headerHeight) headerParams.height = headerHeight

        val toolbarHeight = if (toolbarVisible)
            toolbarDesiredHeight.coerceAtMost((availableForRows - headerHeight).coerceAtLeast(0))
        else 0
        toolbar?.layoutParams?.let { toolbarParams ->
            val targetToolbarHeight = if (toolbarVisible) toolbarHeight else stripHeight
            if (toolbarParams.height != targetToolbarHeight) toolbarParams.height = targetToolbarHeight
        }

        val listParams = findViewById<View>(R.id.clipboard_list_container)?.layoutParams
        if (listParams != null) {
            val listHeight = (availableForRows - headerHeight - toolbarHeight).coerceAtLeast(0)
            if (listParams.height != listHeight) listParams.height = listHeight
            if (listParams is LinearLayout.LayoutParams && listParams.weight != 0f) listParams.weight = 0f
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun initialize() { // needs to be delayed for access to the clipboard views, which are inflated with this layout
        if (this::clipboardAdapter.isInitialized) return
        val colors = Settings.getValues().mColors
        clipboardAdapter = ClipboardAdapter(clipboardLayoutParams, this).apply {
            pinnedIconResId = pinIconId
            selectionChangeListener = { onSelectionChanged() }
        }
        placeholderView = findViewById(R.id.clipboard_empty_view)
        emptyPlaceholderText = placeholderView.text
        clipboardRecyclerView = findViewById<ClipboardHistoryRecyclerView>(R.id.clipboard_list).apply {
            val colCount = resources.getInteger(R.integer.config_clipboard_keyboard_col_count)
            layoutManager = StaggeredGridLayoutManager(colCount, StaggeredGridLayoutManager.VERTICAL)
            @Suppress("deprecation") // "no cache" should be fine according to warning in https://developer.android.com/reference/android/view/ViewGroup#setPersistentDrawingCache(int)
            persistentDrawingCache = PERSISTENT_NO_CACHE
            clipboardLayoutParams.setListProperties(this)
            placeholderView = this@ClipboardHistoryView.placeholderView
            onEditClip = { clipId ->
                val entry = if (this@ClipboardHistoryView::clipboardHistoryManager.isInitialized)
                    clipboardHistoryManager.getHistoryEntryContentOrNull(clipId) else null
                if (entry != null && entry.filename == null) {
                    onClipEditRequested?.invoke(entry.id, entry.text.orEmpty())
                }
            }
        }
        clipboardHeader = findViewById(R.id.clipboard_header)
        clipboardSelectHeader = findViewById(R.id.clipboard_select_header)
        clipboardToolbarScroll = findViewById(R.id.clipboard_toolbar_scroll)
        clipboardToolbarRow = findViewById(R.id.clipboard_toolbar_row)
        headerBackButton = findViewById(R.id.clipboard_header_back)
        headerHistorySwitch = findViewById(R.id.clipboard_header_history_switch)
        headerEditButton = findViewById(R.id.clipboard_header_edit)
        headerMoreButton = findViewById(R.id.clipboard_header_more)
        selectExitButton = findViewById(R.id.clipboard_select_exit)
        selectCountText = findViewById(R.id.clipboard_select_count)
        selectPinButton = findViewById(R.id.clipboard_select_pin)
        selectDeleteButton = findViewById(R.id.clipboard_select_delete)

        val titleText = findViewById<TextView>(R.id.clipboard_header_title)
        titleText.setTextColor(colors.get(ColorType.KEY_TEXT))
        selectCountText.setTextColor(colors.get(ColorType.KEY_TEXT))
        listOf(headerBackButton, headerEditButton, headerMoreButton, selectExitButton, selectDeleteButton).forEach {
            colors.setColor(it, ColorType.TOOL_BAR_KEY)
        }
        colors.setColor(selectPinButton, ColorType.CLIPBOARD_PIN)
        selectPinButton.setImageResource(if (pinIconId != 0) pinIconId else R.drawable.ic_clipboard_pin_lxx)
        val keyText = colors.get(ColorType.KEY_TEXT)
        val accent = colors.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND)
        val switchStates = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        headerHistorySwitch.thumbTintList = ColorStateList(switchStates, intArrayOf(accent, keyText))
        headerHistorySwitch.trackTintList = ColorStateList(
            switchStates,
            intArrayOf(
                ColorUtils.setAlphaComponent(accent, 128),
                ColorUtils.setAlphaComponent(keyText, 80)
            )
        )
        headerBackButton.setOnClickListener { closeClipboard() }
        headerEditButton.setOnClickListener { enterSelectMode() }
        headerMoreButton.setOnClickListener { setToolbarRowVisible(!toolbarRowVisible) }
        headerHistorySwitch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressHistorySwitch) return@setOnCheckedChangeListener
            onHistorySwitchChanged(isChecked)
        }
        selectExitButton.setOnClickListener { exitSelectMode() }
        selectPinButton.setOnClickListener { pinOrUnpinSelected() }
        selectDeleteButton.setOnClickListener { deleteSelected() }
        updateMoreButtonState()

        getEnabledClipboardToolbarKeys(context.prefs()).filterNot { it == ToolbarKey.CLOSE_HISTORY }.forEach {
            val key = createToolbarKey(context, it)
            clipboardToolbarRow.addView(key)
            key.setOnClickListener(this@ClipboardHistoryView)
            key.setOnLongClickListener(this@ClipboardHistoryView)
            colors.setColor(key, ColorType.TOOL_BAR_KEY)
            colors.setBackground(key, ColorType.STRIP_BACKGROUND)
            toolbarKeys.add(key)
        }
    }

    private fun setupClipKey(params: KeyDrawParams) {
        clipboardAdapter.apply {
            itemTypeFace = params.mTypeface
            itemTextColor = params.mTextColor
            itemTextSize = params.mLabelSize.toFloat()
        }
    }

    private fun setupToolbarKeys() {
        // set layout params
        val toolbarKeyLayoutParams = LayoutParams(resources.getDimensionPixelSize(R.dimen.config_suggestions_strip_edge_key_width), LayoutParams.MATCH_PARENT)
        toolbarKeys.forEach { it.layoutParams = toolbarKeyLayoutParams }
    }

    private fun setupBottomRowKeyboard(editorInfo: EditorInfo, listener: KeyboardActionListener) {
        val keyboardView = findViewById<MainKeyboardView>(R.id.bottom_row_keyboard)
        keyboardView.setKeyboardActionListener(listener)
        PointerTracker.switchTo(keyboardView)
        val kls = KeyboardLayoutSet.Builder.buildEmojiClipBottomRow(context, editorInfo)
        val keyboard = kls.getKeyboard(KeyboardElement.CLIPBOARD_BOTTOM_ROW)
        keyboardView.setKeyboard(keyboard)
    }

    fun setHardwareAcceleratedDrawingEnabled(enabled: Boolean) {
        if (!enabled) return
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun startClipboardHistory(
            historyManager: ClipboardHistoryManager,
            keyVisualAttr: KeyVisualAttributes?,
            editorInfo: EditorInfo,
            keyboardActionListener: KeyboardActionListener
    ) {
        clipboardHistoryManager = historyManager
        initialize()
        setupToolbarKeys()
        historyManager.prepareClipboardHistory()
        historyManager.setHistoryChangeListener(this)
        clipboardAdapter.clipboardHistoryManager = historyManager

        val params = KeyDrawParams()
        params.updateParams(clipboardLayoutParams.bottomRowKeyboardHeight, keyVisualAttr)
        val settings = Settings.getInstance()
        KeyboardTypeface.customTypeface()?.let { params.mTypeface = it }
        setupClipKey(params)
        setupBottomRowKeyboard(editorInfo, keyboardActionListener)

        placeholderView.apply {
            KeyboardTypeface.applyToTextView(this)
            setTextColor(params.mTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, params.mLabelSize.toFloat() * 2)
        }
        clipboardRecyclerView.apply {
            adapter = clipboardAdapter
            val keyboardWidth = ResourceUtils.getKeyboardWidth(context, settings.current)
            layoutParams.width = keyboardWidth
            // new ClipboardLayoutParams means ClipboardAdapter has wrong gaps, but that's ok (only relevant when resizing floating keyboard)
            ClipboardLayoutParams(context).setListProperties(this)

            // set side padding
            val keyboardAttr = context.obtainStyledAttributes(
                null, R.styleable.Keyboard, R.attr.keyboardStyle, R.style.Keyboard)
            val leftPadding = (keyboardAttr.getFraction(R.styleable.Keyboard_keyboardLeftPadding,
                keyboardWidth, keyboardWidth, 0f)
                    * settings.current.mSidePaddingScale).toInt()
            val rightPadding =  (keyboardAttr.getFraction(R.styleable.Keyboard_keyboardRightPadding,
                keyboardWidth, keyboardWidth, 0f)
                    * settings.current.mSidePaddingScale).toInt()
            keyboardAttr.recycle()
            val cardMargin = clipboardLayoutParams.cardMargin
            setPadding(leftPadding + cardMargin, paddingTop, rightPadding + cardMargin, paddingBottom)
        }

        clipboardAdapter.resetSelection()
        suppressSelectionAnnouncement = false
        lastAnnouncedSelectCount = 0
        clipboardHeader.isVisible = true
        clipboardSelectHeader.isGone = true
        setToolbarRowVisible(false)
        syncHistoryEnabledFromPrefs()
        updateSelectHeader()
        clipboardAdapter.notifyDataSetChanged()

        // absurd workaround so Android sets the correct color from stateList (depending on "activated")
        toolbarKeys.forEach { it.isEnabled = false; it.isEnabled = true }
    }

    fun stopClipboardHistory() {
        if (!this::clipboardAdapter.isInitialized) return
        clipboardAdapter.resetSelection()
        suppressSelectionAnnouncement = false
        lastAnnouncedSelectCount = 0
        setToolbarRowVisible(false)
        clipboardHeader.isVisible = true
        clipboardSelectHeader.isGone = true
        updateSelectHeader()
        clipboardRecyclerView.adapter = null
        clipboardHistoryManager.setHistoryChangeListener(null)
        clipboardAdapter.clipboardHistoryManager = null
    }

    private fun closeClipboard() {
        keyboardActionListener.onCodeInput(KeyCode.CLIPBOARD, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false)
    }

    private fun setToolbarRowVisible(visible: Boolean) {
        if (toolbarRowVisible == visible) {
            updateMoreButtonState()
            return
        }
        toolbarRowVisible = visible
        if (this::clipboardToolbarScroll.isInitialized) {
            clipboardToolbarScroll.visibility = if (visible) View.VISIBLE else View.GONE
        }
        updateMoreButtonState()
        requestLayout()
    }

    private fun updateMoreButtonState() {
        if (!this::headerMoreButton.isInitialized) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            headerMoreButton.stateDescription = context.getString(
                if (toolbarRowVisible) R.string.clipboard_more_keys_expanded
                else R.string.clipboard_more_keys_collapsed
            )
        }
    }

    private fun syncHistoryEnabledFromPrefs() {
        if (!this::clipboardAdapter.isInitialized) return
        val enabled = context.prefs().getBoolean(Settings.PREF_ENABLE_CLIPBOARD_HISTORY, Defaults.PREF_ENABLE_CLIPBOARD_HISTORY)
        suppressHistorySwitch = true
        headerHistorySwitch.isChecked = enabled
        suppressHistorySwitch = false
        applyHistoryEnabled(enabled)
    }

    private fun applyHistoryEnabled(enabled: Boolean) {
        if (!this::clipboardAdapter.isInitialized) return
        clipboardAdapter.historyEnabled = enabled
        placeholderView.text = if (enabled) emptyPlaceholderText else context.getString(R.string.clipboard_history_disabled)
        clipboardAdapter.notifyDataSetChanged()
    }

    private fun onHistorySwitchChanged(enabled: Boolean) {
        if (!enabled) ClipboardDao.getInstance(context)?.clearNonPinned()
        context.prefs().edit { putBoolean(Settings.PREF_ENABLE_CLIPBOARD_HISTORY, enabled) }
        syncHistoryEnabledFromPrefs()
    }

    private fun enterSelectMode() {
        if (!this::clipboardAdapter.isInitialized || clipboardAdapter.selectMode) return
        setToolbarRowVisible(false)
        clipboardHeader.isGone = true
        clipboardSelectHeader.isVisible = true
        suppressSelectionAnnouncement = true
        clipboardAdapter.enterSelectMode()
        suppressSelectionAnnouncement = false
        lastAnnouncedSelectCount = 0
        updateSelectHeader()
        focusAndAnnounce(selectExitButton, context.getString(R.string.clipboard_select_mode_entered, 0))
    }

    private fun exitSelectMode() {
        if (!this::clipboardAdapter.isInitialized) return
        suppressSelectionAnnouncement = true
        clipboardAdapter.exitSelectMode()
        suppressSelectionAnnouncement = false
        clipboardHeader.isVisible = true
        clipboardSelectHeader.isGone = true
        updateSelectHeader()
        focusAndAnnounce(headerBackButton, context.getString(R.string.clipboard_select_mode_off))
    }

    private fun focusAndAnnounce(button: View, text: CharSequence) {
        ViewCompat.performAccessibilityAction(
            button,
            AccessibilityNodeInfoCompat.ACTION_ACCESSIBILITY_FOCUS,
            null
        )
        announce(button, text)
    }

    private fun onSelectionChanged() {
        updateSelectHeader()
        if (!suppressSelectionAnnouncement && clipboardAdapter.selectMode) {
            val count = clipboardAdapter.selectedIds.size
            if (count != lastAnnouncedSelectCount) {
                lastAnnouncedSelectCount = count
                announce(selectExitButton, context.getString(R.string.clipboard_selected_count, count))
            }
        }
    }

    private fun announce(view: View, text: CharSequence) {
        if (AccessibilityUtils.instance.isAccessibilityEnabled) {
            AccessibilityUtils.instance.announceForAccessibility(view, text)
        }
    }

    private fun updateSelectHeader() {
        if (!this::clipboardAdapter.isInitialized || !this::selectCountText.isInitialized) return
        val ids = clipboardAdapter.selectedIds
        selectCountText.text = context.getString(R.string.clipboard_selected_count, ids.size)
        val hasSelection = ids.isNotEmpty()
        selectPinButton.isEnabled = hasSelection
        selectDeleteButton.isEnabled = hasSelection
        val allPinned = hasSelection && ids.all {
            clipboardHistoryManager.getHistoryEntryContentOrNull(it)?.isPinned == true
        }
        selectPinButton.contentDescription = context.getString(
            if (hasSelection && allPinned) R.string.clipboard_unpin_selected else R.string.clipboard_pin_selected
        )
    }

    private fun pinOrUnpinSelected() {
        val ids = clipboardAdapter.selectedIds.toList()
        if (ids.isEmpty()) return
        val anyUnpinned = ids.any { clipboardHistoryManager.getHistoryEntryContentOrNull(it)?.isPinned == false }
        clipboardHistoryManager.setClipsPinned(ids, anyUnpinned)
        clipboardAdapter.notifyDataSetChanged()
        updateSelectHeader()
    }

    private fun deleteSelected() {
        val ids = clipboardAdapter.selectedIds.toList()
        if (ids.isEmpty()) return
        clipboardHistoryManager.deleteClips(ids)
        exitSelectMode()
    }

    override fun onClick(view: View) {
        if (view.tag is ToolbarKey) {
            onClickToolbarKey(view) {
                keyboardActionListener.onCodeInput(it, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false)
            }
        }
    }

    override fun onLongClick(view: View): Boolean {
        if (view.tag is ToolbarKey) {
            onLongClickToolbarKey(view) { code, isRepeat ->
                keyboardActionListener.onCodeInput(code, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, isRepeat)
            }
            return true
        }
        return false
    }

    override fun onKeyDown(clipId: Long) {
        keyboardActionListener.onPressKey(KeyCode.NOT_SPECIFIED, 0, 1, HapticEvent.KEY_PRESS)
    }

    override fun onKeyUp(clipId: Long) {
        val clipContent = clipboardHistoryManager.getHistoryEntryContent(clipId)
        if (clipContent?.filename != null) keyboardActionListener.onContent(clipContent.getContentInfo(context))
        else keyboardActionListener.onTextInput(clipContent?.text)
        keyboardActionListener.onReleaseKey(KeyCode.NOT_SPECIFIED, false)
        if (Settings.getValues().mAlphaAfterClipHistoryEntry)
            keyboardActionListener.onCodeInput(KeyCode.ALPHA, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false)
    }

    override fun onClipInserted(position: Int) {
        clipboardAdapter.notifyItemInserted(position)
        clipboardRecyclerView.smoothScrollToPosition(position)
    }

    override fun onClipsRemoved(position: Int, count: Int) {
        clipboardAdapter.notifyItemRangeRemoved(position, count)
    }

    override fun onClipMoved(oldPosition: Int, newPosition: Int) {
        clipboardAdapter.notifyItemMoved(oldPosition, newPosition)
        clipboardAdapter.notifyItemChanged(newPosition)
        if (newPosition < oldPosition) clipboardRecyclerView.smoothScrollToPosition(newPosition)
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) {
        if (!this::clipboardAdapter.isInitialized) return
        setToolbarButtonsActivatedStateOnPrefChange(clipboardToolbarRow, key)
        if (key == Settings.PREF_ENABLE_CLIPBOARD_HISTORY) {
            syncHistoryEnabledFromPrefs()
        }

        // The setting can only be changed from a settings screen, but adding it to this listener seems necessary: https://github.com/HeliBorg/HeliBoard/pull/1903#issuecomment-3478424606
        if (::clipboardHistoryManager.isInitialized && key == Settings.PREF_CLIPBOARD_HISTORY_PINNED_FIRST) {
            // Ensure settings are reloaded first
            Settings.getInstance().onSharedPreferenceChanged(prefs, key)
            clipboardHistoryManager.sortHistoryEntries()
            clipboardAdapter.notifyDataSetChanged()
        }
    }
}
