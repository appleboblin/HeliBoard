// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Matrix
import android.graphics.Rect
import android.os.Build
import android.os.Looper
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.Switch
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.clipboard.ClipboardAdapter
import helium314.keyboard.keyboard.clipboard.ClipboardHistoryRecyclerView
import helium314.keyboard.keyboard.clipboard.ClipboardHistoryView
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.database.Database
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.createPrefKeyForBooleanSettings
import helium314.keyboard.latin.settings.findIndexOfDefaultSetting
import helium314.keyboard.latin.utils.BackgroundGatheringCache
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.ToolbarKey
import helium314.keyboard.latin.utils.ToolbarMode
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.useBackgroundGathering
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAccessibilityManager
import java.io.File
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowLocaleManagerCompat::class,
    ShadowInputMethodManager2::class,
    ShadowInputMethodService::class,
    ShadowHandler::class,
    ShadowFacilitator2::class,
])
class ClipboardHeaderTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var latinIME: LatinIME
    private lateinit var inputView: View
    private var shownDecor: View? = null

    private fun showInputViewWindow() {
        val decor = inputView.rootView
        val windowManager = context.getSystemService(WindowManager::class.java)
        windowManager.addView(
            decor,
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
        )
        shownDecor = decor
        (inputView.parent as? View)?.visibility = View.VISIBLE
        // Robolectric's WindowManager does not mark the host app-visible, and a traversal
        // clears accessibility focus while the host is considered hidden.
        decor.parent?.let { root ->
            runCatching {
                root.javaClass.getDeclaredField("mAppVisible").apply { isAccessible = true }
                    .setBoolean(root, true)
            }
        }
    }

    @Before
    fun setUp() {
        reset()
        context.prefs().edit { clear() }
        ShadowFacilitator2.lastAddedWord = ""
        useBackgroundGathering = false
        BackgroundGatheringCache.clear()
        latinIME = Robolectric.setupService(LatinIME::class.java)
        inputView = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        latinIME.setInputView(inputView)
        ShadowInputMethodService.reset()
        ShadowInputMethodService.currentInputType = InputType.TYPE_CLASS_TEXT
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        latinIME.mHandler.onStartInput(editorInfo, false)
        latinIME.mHandler.onStartInputView(editorInfo, false)
        idle()
        showInputViewWindow()
    }

    @After
    fun tearDown() {
        Settings.getInstance().clearSensitiveClipPasted()
        ShadowInputMethodService.reset()
        ShadowAccessibilityManager.reset()
        shownDecor?.let {
            runCatching {
                context.getSystemService(WindowManager::class.java).removeViewImmediate(it)
            }
        }
        shownDecor = null
        context.prefs().edit { clear() }
        reset()
    }

    private fun reset() {
        ClipboardDao.resetForTesting()
        Database.resetForTesting()
        context.deleteDatabase(Database.NAME)
        File(context.filesDir, "clipboard").deleteRecursively()
        File(context.filesDir, "temp_clip").delete()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun addTextClip(text: String, pinned: Boolean = false, offsetMillis: Long = 0): Long {
        val dao = requireNotNull(ClipboardDao.getInstance(context))
        dao.addClip(System.currentTimeMillis() - offsetMillis, pinned, text)
        return requireNotNull(dao.getAll().firstOrNull { it.text == text }).id
    }

    private fun copyText(text: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText("clip", text)
        clipboard.setPrimaryClip(clip)
        ClipDescription::class.java.getMethod("setTimestamp", Long::class.javaPrimitiveType)
            .invoke(clip.description, System.currentTimeMillis())
        latinIME.clipboardHistoryManager.onPrimaryClipChanged()
    }

    private fun toggleClipboard() {
        latinIME.onEvent(
            Event.createSoftwareKeypressEvent(
                KeyCode.CLIPBOARD, 0, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false
            )
        )
        idle()
    }

    private fun openClipboard() {
        toggleClipboard()
        assertTrue(KeyboardSwitcher.getInstance().isShowingClipboardHistory, "clipboard panel should open")
    }

    private fun panel() = inputView.findViewById<ClipboardHistoryView>(R.id.clipboard_history_view)

    private fun recycler() = panel().findViewById<ClipboardHistoryRecyclerView>(R.id.clipboard_list)

    private fun adapter() = recycler().adapter as ClipboardAdapter

    private fun cardFor(text: String): View {
        val adapter = adapter()
        val position = (0 until adapter.itemCount).first { position ->
            adapter.clipboardHistoryManager?.getHistoryEntry(position)?.text == text
        }
        val holder = adapter.onCreateViewHolder(recycler(), 0)
        adapter.onBindViewHolder(holder, position)
        return holder.itemView
    }

    private fun selectCard(text: String) {
        cardFor(text).performClick()
        idle()
    }

    private fun layoutPanel(panel: ViewGroup) {
        panel.forceLayout()
        panel.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        panel.layout(0, 0, panel.measuredWidth, panel.measuredHeight)
        idle()
    }

    private fun viewBoundsInPanel(panel: ViewGroup, view: View): Rect {
        val rect = Rect(0, 0, view.width, view.height)
        panel.offsetDescendantRectToMyCoords(view, rect)
        return rect
    }

    private fun setLandscapeHeightScale(scale: Float) {
        assertEquals(
            Configuration.ORIENTATION_LANDSCAPE,
            context.resources.configuration.orientation,
            "this helper sets the landscape height-scale preference"
        )
        val settings = Settings.getValues()
        val key = createPrefKeyForBooleanSettings(
            Settings.PREF_KEYBOARD_HEIGHT_SCALE_PREFIX,
            findIndexOfDefaultSetting(true, false),
            2
        )
        context.prefs().edit { putFloat(key, scale) }
        Settings.getInstance().loadSettings(latinIME, settings.mLocale, settings.mInputAttributes)
        assertEquals(scale, Settings.getValues().mKeyboardHeightScale, "height scale must be loaded")
    }

    private fun setHiddenToolbarKeepingClipboardStrip() {
        val settings = Settings.getValues()
        context.prefs().edit {
            putString(Settings.PREF_TOOLBAR_MODE, "HIDDEN")
            putBoolean(Settings.PREF_TOOLBAR_HIDING_GLOBAL, false)
        }
        Settings.getInstance().loadSettings(latinIME, settings.mLocale, settings.mInputAttributes)
        assertEquals(ToolbarMode.HIDDEN, Settings.getValues().mToolbarMode, "toolbar mode must be Hidden")
        assertFalse(
            Settings.getValues().mToolbarHidingGlobal,
            "clipboard and emoji toolbars must not be hidden too"
        )
    }

    private fun expectedPanelHeight(panel: ViewGroup): Int {
        val res = context.resources
        return ResourceUtils.getSecondaryKeyboardHeight(res, Settings.getValues()) +
                res.getDimensionPixelSize(R.dimen.config_suggestions_strip_height) +
                panel.paddingTop + panel.paddingBottom
    }

    private fun openMoreRowAndAssertBottomRowInside(panel: ViewGroup, expectedHeight: Int) {
        val bottomRow = panel.findViewById<View>(R.id.bottom_row_keyboard)
        val listFrame = panel.findViewById<View>(R.id.clipboard_list).parent as View
        layoutPanel(panel)
        assertEquals(expectedHeight, panel.height, "the panel must stay at the keyboard height")
        panel.findViewById<View>(R.id.clipboard_header_more).performClick()
        idle()
        layoutPanel(panel)
        assertEquals(
            expectedHeight,
            panel.height,
            "opening the ⋯ row must not grow the panel taller than the keyboard"
        )
        val bottomBounds = viewBoundsInPanel(panel, bottomRow)
        assertTrue(bottomRow.height > 0, "the bottom row must have a height")
        assertTrue(
            bottomBounds.top >= 0 && bottomBounds.bottom <= panel.height,
            "the bottom row ($bottomBounds) must be fully inside the panel (height ${panel.height})"
        )
        assertTrue(listFrame.height >= 0, "the clip list must not have a negative height")
    }

    private fun assertLowHeightLandscapeMoreRowKeepsBottomRowInside(hiddenToolbar: Boolean = false) {
        setLandscapeHeightScale(0.3f)
        if (hiddenToolbar) setHiddenToolbarKeepingClipboardStrip()
        addTextClip("first clip")
        openClipboard()
        val panel = panel()
        val expectedHeight = expectedPanelHeight(panel)
        val headerContainer = panel.findViewById<View>(R.id.clipboard_header_container)
        layoutPanel(panel)
        val closedHeaderHeight = headerContainer.height
        openMoreRowAndAssertBottomRowInside(panel, expectedHeight)
        assertTrue(headerContainer.height > 0, "the header must stay visible")
        assertTrue(
            headerContainer.height <= closedHeaderHeight,
            "the header must not get taller when the panel is short"
        )
    }

    private fun dispatchTouch(panel: View, action: Int, x: Float, y: Float, eventTime: Long = 0L) {
        val event = MotionEvent.obtain(0L, eventTime, action, x, y, 0)
        try {
            panel.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    private fun tapPanel(panel: View, x: Float, y: Float) {
        dispatchTouch(panel, MotionEvent.ACTION_DOWN, x, y, 0L)
        dispatchTouch(panel, MotionEvent.ACTION_UP, x, y, 10L)
        idle()
    }

    private fun stateDescription(view: View): String? {
        @Suppress("NewApi")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) view.stateDescription?.toString()
        else view.contentDescription?.toString()
    }

    private fun enableAccessibility(): ShadowAccessibilityManager {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val shadow = shadowOf(manager) as ShadowAccessibilityManager
        shadow.setEnabled(true)
        shadow.setTouchExplorationEnabled(true)
        return shadow
    }

    private fun announcements(shadow: ShadowAccessibilityManager): List<String> =
        shadow.sentAccessibilityEvents
            .filter { it.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT }
            .map { it.text.joinToString("") }

    @Test
    fun hidingKeyboardDoesNotReopenClipboardOnNextField() {
        addTextClip("first")
        openClipboard()
        // While the IME window is hidden the clipboard view's own visibility flag
        // stays visible, so the shown-state check must tell the window is hidden.
        inputView.visibility = View.GONE
        latinIME.mHandler.onFinishInputView(false)
        latinIME.onWindowHidden()
        idle()
        assertFalse(
            KeyboardSwitcher.getInstance().isShowingClipboardHistory,
            "a hidden keyboard must not be showing the clipboard"
        )

        latinIME.mHandler.onStartInputView(
            EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT },
            false
        )
        latinIME.onWindowShown()
        inputView.visibility = View.VISIBLE
        idle()
        assertFalse(
            KeyboardSwitcher.getInstance().isShowingClipboardHistory,
            "the clipboard must not reopen after the keyboard was hidden and shown again"
        )
        assertFalse(panel().isVisible, "the panel must stay closed until the clipboard key is tapped")
    }

    @Test
    fun moreButtonDescribesItsExpandedAndCollapsedState() {
        addTextClip("first")
        openClipboard()
        val more = panel().findViewById<View>(R.id.clipboard_header_more)
        assertEquals("collapsed", stateDescription(more))
        more.performClick()
        idle()
        assertEquals("expanded", stateDescription(more))
        more.performClick()
        idle()
        assertEquals("collapsed", stateDescription(more))
    }

    @Test
    fun openingMoreRowKeepsThePanelHeightFixed() {
        addTextClip("first")
        openClipboard()
        val panel = panel()
        val res = context.resources
        val minTouchPx = ceil(48f * res.displayMetrics.density).toInt()
        val headerHeight = res.getDimensionPixelSize(R.dimen.config_clipboard_header_height)
        val oldPanelHeight = ResourceUtils.getSecondaryKeyboardHeight(res, Settings.getValues()) +
                res.getDimensionPixelSize(R.dimen.config_suggestions_strip_height) +
                panel.paddingTop + panel.paddingBottom
        fun measuredHeight(): Int {
            panel.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            return panel.measuredHeight
        }
        val closedHeight = measuredHeight()
        assertTrue(closedHeight > 0)
        assertEquals(
            headerHeight,
            panel.findViewById<View>(R.id.clipboard_header_container).height,
            "the taller header must be applied before checking the panel height"
        )
        assertTrue(
            headerHeight >= minTouchPx,
            "header height $headerHeight px is below 48 dp ($minTouchPx px)"
        )
        assertEquals(
            oldPanelHeight,
            closedHeight,
            "the panel height with ⋯ closed must stay what it was before the taller header"
        )
        panel.findViewById<View>(R.id.clipboard_header_more).performClick()
        idle()
        assertEquals(
            oldPanelHeight,
            measuredHeight(),
            "opening the ⋯ row must keep the panel at the old height, taking its space from the list"
        )
    }

    @Test
    fun headerIsAtLeast48DpTallInNormalAndSelectMode() {
        addTextClip("first clip")
        openClipboard()
        val panel = panel()
        val res = context.resources
        val minTouchPx = ceil(48f * res.displayMetrics.density).toInt()
        val headerHeight = res.getDimensionPixelSize(R.dimen.config_clipboard_header_height)
        assertTrue(
            headerHeight >= minTouchPx,
            "config_clipboard_header_height is $headerHeight px, below 48 dp ($minTouchPx px)"
        )
        val container = panel.findViewById<View>(R.id.clipboard_header_container)
        val normalHeader = panel.findViewById<View>(R.id.clipboard_header)
        val selectHeader = panel.findViewById<View>(R.id.clipboard_select_header)

        layoutPanel(panel)
        assertEquals(headerHeight, container.height, "normal header must use config_clipboard_header_height")
        assertTrue(
            container.height >= minTouchPx,
            "normal header is ${container.height} px tall, below 48 dp ($minTouchPx px)"
        )
        assertEquals(headerHeight, normalHeader.height, "normal header row must fill the header height")
        assertTrue(
            normalHeader.height >= minTouchPx,
            "normal header row is ${normalHeader.height} px tall, below 48 dp"
        )

        panel.findViewById<View>(R.id.clipboard_header_edit).performClick()
        idle()
        layoutPanel(panel)
        assertEquals(headerHeight, container.height, "select-mode header must use config_clipboard_header_height")
        assertEquals(headerHeight, selectHeader.height, "select-mode header row must fill the header height")
        assertTrue(
            selectHeader.height >= minTouchPx,
            "select-mode header row is ${selectHeader.height} px tall, below 48 dp"
        )
    }

    @Test
    fun headerButtonsHaveMinimumTouchTargetsWithoutChangingTheBar() {
        addTextClip("first clip")
        openClipboard()
        val panel = panel()
        val res = context.resources
        val density = res.displayMetrics.density
        val minTouchPx = ceil(48f * density).toInt()
        val headerHeight = res.getDimensionPixelSize(R.dimen.config_clipboard_header_height)
        val stripHeight = res.getDimensionPixelSize(R.dimen.config_suggestions_strip_height)
        val edgeKeyWidth = res.getDimensionPixelSize(R.dimen.config_suggestions_strip_edge_key_width)
        val oldIconRoom = edgeKeyWidth - 2 * (8f * density).roundToInt()
        val headerContainer = panel.findViewById<View>(R.id.clipboard_header_container)
        val header = panel.findViewById<View>(R.id.clipboard_header)
        val selectHeader = panel.findViewById<View>(R.id.clipboard_select_header)
        val normalHeaderButtons = listOf(
            R.id.clipboard_header_back,
            R.id.clipboard_header_history_switch,
            R.id.clipboard_header_edit,
            R.id.clipboard_header_more
        )
        val selectHeaderButtons = listOf(
            R.id.clipboard_select_exit,
            R.id.clipboard_select_pin,
            R.id.clipboard_select_delete
        )
        val expectedPanelHeight = ResourceUtils.getSecondaryKeyboardHeight(res, Settings.getValues()) +
                stripHeight + panel.paddingTop + panel.paddingBottom

        fun assertButtonsFillHeaderAndKeepIcons(buttonIds: List<Int>, activeHeader: View) {
            assertEquals(headerHeight, headerContainer.height, "header height must match config_clipboard_header_height")
            assertEquals(headerHeight, activeHeader.height, "visible header row height must fill the header")
            assertEquals(expectedPanelHeight, panel.measuredHeight, "the panel height must not change")
            val headerBounds = viewBoundsInPanel(panel, activeHeader)
            buttonIds.forEach { id ->
                val view = panel.findViewById<View>(id)
                val name = res.getResourceEntryName(id)
                assertTrue(
                    view.width >= minTouchPx,
                    "$name is ${view.width} px wide, below 48 dp ($minTouchPx px)"
                )
                assertTrue(
                    view.height >= minTouchPx,
                    "$name is ${view.height} px tall, below 48 dp ($minTouchPx px)"
                )
                assertEquals(headerHeight, view.height, "$name must fill the header height")
                val bounds = viewBoundsInPanel(panel, view)
                assertEquals(headerBounds.top, bounds.top, "$name must start at the header top")
                assertEquals(headerBounds.bottom, bounds.bottom, "$name must end at the header bottom")
                if (view is ImageButton) {
                    val drawable = requireNotNull(view.drawable) { "$name must have an icon" }
                    val values = FloatArray(9)
                    view.imageMatrix.getValues(values)
                    val expectedWidth = min(drawable.intrinsicWidth, oldIconRoom).toFloat()
                    val expectedHeight = min(drawable.intrinsicHeight, oldIconRoom).toFloat()
                    val drawnWidth = drawable.intrinsicWidth * values[Matrix.MSCALE_X]
                    val drawnHeight = drawable.intrinsicHeight * values[Matrix.MSCALE_Y]
                    assertEquals(expectedWidth, drawnWidth, 1f, "$name icon width must stay unchanged")
                    assertEquals(expectedHeight, drawnHeight, 1f, "$name icon height must stay unchanged")
                }
            }
        }

        layoutPanel(panel)
        assertButtonsFillHeaderAndKeepIcons(normalHeaderButtons, header)

        panel.findViewById<View>(R.id.clipboard_header_edit).performClick()
        idle()
        selectCard("first clip")
        layoutPanel(panel)
        assertButtonsFillHeaderAndKeepIcons(selectHeaderButtons, selectHeader)
        assertEquals(View.GONE, header.visibility)
        assertEquals(View.VISIBLE, selectHeader.visibility)
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-mdpi")
    fun lowHeightLandscapeWithMoreRowOpenShrinksHeaderAndKeepsBottomRowInside() {
        setLandscapeHeightScale(0.3f)
        addTextClip("first clip")
        openClipboard()
        val panel = panel()
        val res = context.resources
        val fullHeaderHeight = res.getDimensionPixelSize(R.dimen.config_clipboard_header_height)
        val stripHeight = res.getDimensionPixelSize(R.dimen.config_suggestions_strip_height)
        val headerContainer = panel.findViewById<View>(R.id.clipboard_header_container)
        val bottomRow = panel.findViewById<View>(R.id.bottom_row_keyboard)
        val listFrame = panel.findViewById<View>(R.id.clipboard_list).parent as View

        layoutPanel(panel)
        assertEquals(
            ceil(48f * res.displayMetrics.density).toInt(),
            fullHeaderHeight,
            "the full header must be the 48 dp clipboard header height"
        )
        assertEquals(
            fullHeaderHeight,
            headerContainer.height,
            "with the ⋯ row closed there is room for the full header"
        )

        panel.findViewById<View>(R.id.clipboard_header_more).performClick()
        idle()
        layoutPanel(panel)
        // values-land uses a 36 dp suggestion strip (the default strip height is 40 dp).
        assertEquals(
            stripHeight,
            headerContainer.height,
            "when space is short the header must shrink to the suggestion-strip height ($stripHeight px)"
        )
        assertEquals(
            stripHeight,
            panel.findViewById<View>(R.id.clipboard_header).height,
            "the visible header row must fill the shortened header"
        )
        val bottomBounds = viewBoundsInPanel(panel, bottomRow)
        assertTrue(bottomRow.height > 0, "the bottom row must have a height")
        assertTrue(
            bottomBounds.top >= 0 && bottomBounds.bottom <= panel.height,
            "the bottom row ($bottomBounds) must be fully inside the panel (height ${panel.height})"
        )
        assertTrue(
            listFrame.height > 0,
            "the clip list must still have room before the header shrinks no further"
        )
    }

    @Test
    @Config(qualifiers = "w568dp-h320dp-land-mdpi")
    fun lowHeightSmallLandscapeWithMoreRowOpenKeepsBottomRowInside() {
        assertLowHeightLandscapeMoreRowKeepsBottomRowInside()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land-mdpi")
    fun lowHeightMediumLandscapeWithMoreRowOpenKeepsBottomRowInside() {
        assertLowHeightLandscapeMoreRowKeepsBottomRowInside()
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-mdpi")
    fun hiddenToolbarWithMoreRowOpenKeepsBottomRowInside() {
        assertLowHeightLandscapeMoreRowKeepsBottomRowInside(hiddenToolbar = true)
    }

    @Test
    @Config(qualifiers = "w568dp-h320dp-land-mdpi")
    fun hiddenToolbarSmallLandscapeWithMoreRowOpenKeepsBottomRowInside() {
        assertLowHeightLandscapeMoreRowKeepsBottomRowInside(hiddenToolbar = true)
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-mdpi")
    fun moreRowOpenKeepsFullHeaderWhenThereIsRoom() {
        addTextClip("first clip")
        openClipboard()
        val panel = panel()
        val res = context.resources
        val fullHeaderHeight = res.getDimensionPixelSize(R.dimen.config_clipboard_header_height)
        val headerContainer = panel.findViewById<View>(R.id.clipboard_header_container)
        panel.findViewById<View>(R.id.clipboard_header_more).performClick()
        idle()
        layoutPanel(panel)
        assertEquals(
            fullHeaderHeight,
            headerContainer.height,
            "a roomy panel must keep the full 48 dp header with the ⋯ row open"
        )
        val bottomBounds = viewBoundsInPanel(panel, panel.findViewById(R.id.bottom_row_keyboard))
        assertTrue(
            bottomBounds.top >= 0 && bottomBounds.bottom <= panel.height,
            "the bottom row ($bottomBounds) must be fully inside the panel (height ${panel.height})"
        )
    }

    @Test
    fun tapBelowHeaderReachesEditingKeyInsteadOfHeaderButton() {
        addTextClip("first clip")
        openClipboard()
        val panel = panel()
        val header = panel.findViewById<View>(R.id.clipboard_header)
        panel.findViewById<View>(R.id.clipboard_header_more).performClick()
        idle()
        layoutPanel(panel)
        val res = context.resources
        val headerHeight = res.getDimensionPixelSize(R.dimen.config_clipboard_header_height)
        val minTouchPx = ceil(48f * res.displayMetrics.density).toInt()
        val headerContainer = panel.findViewById<View>(R.id.clipboard_header_container)
        assertEquals(headerHeight, headerContainer.height, "header height must match config_clipboard_header_height")
        assertTrue(
            headerContainer.height >= minTouchPx,
            "header height ${headerContainer.height} px is below 48 dp ($minTouchPx px)"
        )
        val headerBottom = viewBoundsInPanel(panel, header).bottom
        val row = panel.findViewById<android.view.ViewGroup>(R.id.clipboard_toolbar_row)
        val clear = (0 until row.childCount)
            .map { row.getChildAt(it) }
            .first { it.tag == ToolbarKey.CLEAR_CLIPBOARD }
        val clearBounds = viewBoundsInPanel(panel, clear)
        assertEquals(headerBottom, clearBounds.top, "editing keys should start right below the header")
        val x = clearBounds.exactCenterX()
        val y = (headerBottom + 1).toFloat()
        assertTrue(clearBounds.contains(x.toInt(), y.toInt()), "the tap point must be on Clear")

        tapPanel(panel, x, y)

        assertTrue(
            KeyboardSwitcher.getInstance().isShowingClipboardHistory,
            "a tap 1 px below the header must not press Back"
        )
        assertEquals(
            0,
            latinIME.clipboardHistoryManager.getHistorySize(),
            "a tap 1 px below the header must reach Clear in the editing row"
        )
        assertEquals(View.VISIBLE, panel.findViewById<View>(R.id.clipboard_header_container).visibility)
    }

    @Test
    fun tapAtTopOfSelectedCardReachesTheCardInsteadOfDelete() {
        addTextClip("first clip")
        addTextClip("second clip", offsetMillis = 1000)
        openClipboard()
        val panel = panel()
        panel.findViewById<View>(R.id.clipboard_header_edit).performClick()
        idle()
        layoutPanel(panel)
        val res = context.resources
        val headerHeight = res.getDimensionPixelSize(R.dimen.config_clipboard_header_height)
        val minTouchPx = ceil(48f * res.displayMetrics.density).toInt()
        val headerContainer = panel.findViewById<View>(R.id.clipboard_header_container)
        assertEquals(headerHeight, headerContainer.height, "header height must match config_clipboard_header_height")
        assertTrue(
            headerContainer.height >= minTouchPx,
            "header height ${headerContainer.height} px is below 48 dp ($minTouchPx px)"
        )
        val delete = panel.findViewById<View>(R.id.clipboard_select_delete)
        val deleteBounds = viewBoundsInPanel(panel, delete)
        val list = panel.findViewById<android.view.ViewGroup>(R.id.clipboard_list)
        val card = (0 until list.childCount)
            .map { list.getChildAt(it) }
            .first { child ->
                val bounds = viewBoundsInPanel(panel, child)
                bounds.contains(deleteBounds.exactCenterX().toInt(), bounds.top + 1)
            }
        card.performClick()
        idle()
        assertEquals("1 selected", panel.findViewById<TextView>(R.id.clipboard_select_count).text.toString())
        layoutPanel(panel)
        val selectedCard = (0 until list.childCount)
            .map { list.getChildAt(it) }
            .first { it.tag == card.tag }
        val cardBounds = viewBoundsInPanel(panel, selectedCard)
        val x = deleteBounds.exactCenterX()
        val y = (cardBounds.top + 1).toFloat()
        assertTrue(cardBounds.contains(x.toInt(), y.toInt()), "the tap point must be at the top of the card")
        assertTrue(y > headerBottom(panel), "the tap point must be below the header")

        tapPanel(panel, x, y)

        assertEquals(View.VISIBLE, panel.findViewById<View>(R.id.clipboard_select_header).visibility)
        assertEquals(2, latinIME.clipboardHistoryManager.getHistorySize(), "tapping the card must not press Delete")
        assertTrue(adapter().selectedIds.isEmpty(), "the tap must reach the card and toggle its selection")
        assertEquals("0 selected", panel.findViewById<TextView>(R.id.clipboard_select_count).text.toString())
    }

    private fun headerBottom(panel: ViewGroup): Int =
        viewBoundsInPanel(panel, panel.findViewById(R.id.clipboard_header)).bottom

    @Test
    fun selectModeMovesAccessibilityFocusAndAnnouncesModeAndCounts() {
        addTextClip("first clip")
        addTextClip("second clip", offsetMillis = 1000)
        openClipboard()
        val panel = panel()
        val accessibility = enableAccessibility()
        val selectExit = panel.findViewById<View>(R.id.clipboard_select_exit)
        val back = panel.findViewById<View>(R.id.clipboard_header_back)

        panel.findViewById<View>(R.id.clipboard_header_edit).performClick()
        idle()
        assertTrue(
            selectExit.isAccessibilityFocused,
            "focus must move to the first button in the select-mode header"
        )
        assertEquals(
            listOf("Select mode, 0 selected"),
            announcements(accessibility)
        )

        selectCard("first clip")
        selectCard("second clip")
        selectCard("first clip")
        assertEquals(
            listOf(
                "Select mode, 0 selected",
                "1 selected",
                "2 selected",
                "1 selected"
            ),
            announcements(accessibility)
        )

        selectExit.performClick()
        idle()
        assertTrue(
            back.isAccessibilityFocused,
            "focus must move to the first button in the normal header"
        )
        assertEquals(
            "Select mode off",
            announcements(accessibility).last()
        )
    }

    @Test
    fun headerShowsTitleSwitchAndAccessibleButtons() {
        addTextClip("first")
        openClipboard()
        val panel = panel()
        val title = panel.findViewById<TextView>(R.id.clipboard_header_title)
        assertEquals("Clipboard", title.text.toString())
        val switch = panel.findViewById<Switch>(R.id.clipboard_header_history_switch)
        assertTrue(switch.isChecked)
        listOf(
            R.id.clipboard_header_back,
            R.id.clipboard_header_history_switch,
            R.id.clipboard_header_edit,
            R.id.clipboard_header_more,
            R.id.clipboard_select_exit,
            R.id.clipboard_select_pin,
            R.id.clipboard_select_delete
        ).forEach { id ->
            val view = panel.findViewById<View>(id)
            assertFalse(view.contentDescription.isNullOrBlank(), "header view $id must have a content description")
        }
    }

    @Test
    fun backArrowClosesClipboard() {
        openClipboard()
        panel().findViewById<View>(R.id.clipboard_header_back).performClick()
        idle()
        assertFalse(KeyboardSwitcher.getInstance().isShowingClipboardHistory)
    }

    @Test
    fun backArrowClosesClipboardWhileHistoryIsOffWithoutPasting() {
        addTextClip("first")
        openClipboard()
        val switch = panel().findViewById<Switch>(R.id.clipboard_header_history_switch)
        switch.isChecked = false
        idle()
        assertTrue(KeyboardSwitcher.getInstance().isShowingClipboardHistory)
        panel().findViewById<View>(R.id.clipboard_header_back).performClick()
        idle()
        assertFalse(KeyboardSwitcher.getInstance().isShowingClipboardHistory)
        assertEquals("", ShadowInputMethodService.text, "the back arrow must not paste while history is off")
    }

    @Test
    fun moreButtonShowsAndHidesTheClipboardKeys() {
        addTextClip("first")
        openClipboard()
        val panel = panel()
        val scroll = panel.findViewById<HorizontalScrollView>(R.id.clipboard_toolbar_scroll)
        val row = panel.findViewById<android.view.ViewGroup>(R.id.clipboard_toolbar_row)
        assertEquals(View.GONE, scroll.visibility)
        assertTrue(row.childCount > 0)
        val keys = (0 until row.childCount).map { row.getChildAt(it).tag }.filterIsInstance<ToolbarKey>()
        assertTrue(ToolbarKey.CLEAR_CLIPBOARD in keys)
        assertTrue(ToolbarKey.PASTE in keys)
        assertFalse(ToolbarKey.CLOSE_HISTORY in keys, "close is replaced by the back arrow")
        (0 until row.childCount).forEach {
            assertFalse(row.getChildAt(it).contentDescription.isNullOrBlank())
        }

        panel.findViewById<View>(R.id.clipboard_header_more).performClick()
        idle()
        assertEquals(View.VISIBLE, scroll.visibility)
        panel.findViewById<View>(R.id.clipboard_header_more).performClick()
        idle()
        assertEquals(View.GONE, scroll.visibility)

        // The row starts closed each time the clipboard opens.
        panel.findViewById<View>(R.id.clipboard_header_more).performClick()
        idle()
        assertEquals(View.VISIBLE, scroll.visibility)
        toggleClipboard()
        assertFalse(KeyboardSwitcher.getInstance().isShowingClipboardHistory)
        openClipboard()
        assertEquals(View.GONE, panel().findViewById<HorizontalScrollView>(R.id.clipboard_toolbar_scroll).visibility)
    }

    @Test
    fun toolbarKeyInTheRowKeepsItsAction() {
        addTextClip("first")
        openClipboard()
        val row = panel().findViewById<android.view.ViewGroup>(R.id.clipboard_toolbar_row)
        panel().findViewById<View>(R.id.clipboard_header_more).performClick()
        idle()
        val clear = (0 until row.childCount)
            .map { row.getChildAt(it) }
            .first { it.tag == ToolbarKey.CLEAR_CLIPBOARD }
        clear.performClick()
        idle()
        assertEquals(0, latinIME.clipboardHistoryManager.getHistorySize())
    }

    @Test
    fun historySwitchTurnsHistoryOffAndOnWithoutReopening() {
        addTextClip("pinned", pinned = true, offsetMillis = 2000)
        addTextClip("recent", offsetMillis = 1000)
        openClipboard()
        val panel = panel()
        val switch = panel.findViewById<Switch>(R.id.clipboard_header_history_switch)
        val placeholder = panel.findViewById<TextView>(R.id.clipboard_empty_view)
        assertEquals(2, adapter().itemCount)

        switch.isChecked = false
        idle()
        assertFalse(context.prefs().getBoolean(Settings.PREF_ENABLE_CLIPBOARD_HISTORY, true))
        assertTrue(KeyboardSwitcher.getInstance().isShowingClipboardHistory, "turning history off must not close the panel")
        assertEquals(1, latinIME.clipboardHistoryManager.getHistorySize(), "turning history off clears unpinned clips")
        assertEquals("pinned", latinIME.clipboardHistoryManager.getHistoryEntry(0)?.text)
        assertEquals(0, adapter().itemCount, "disabled history shows the empty state")
        assertEquals(View.VISIBLE, placeholder.visibility)
        assertEquals(
            context.getString(R.string.clipboard_history_disabled),
            placeholder.text.toString()
        )

        switch.isChecked = true
        idle()
        assertTrue(context.prefs().getBoolean(Settings.PREF_ENABLE_CLIPBOARD_HISTORY, false))
        assertTrue(KeyboardSwitcher.getInstance().isShowingClipboardHistory)
        assertEquals(1, adapter().itemCount, "pinned clips show again without reopening")
        assertEquals(View.INVISIBLE, placeholder.visibility)

        copyText("after enabling")
        idle()
        assertEquals(2, latinIME.clipboardHistoryManager.getHistorySize(), "history saves clips again after re-enabling")
        assertEquals(2, adapter().itemCount)
    }

    @Test
    fun pencilEntersSelectModeAndTapSelectsInsteadOfPasting() {
        addTextClip("first clip")
        addTextClip("second clip", offsetMillis = 1000)
        openClipboard()
        val panel = panel()
        ShadowInputMethodService.reset()

        panel.findViewById<View>(R.id.clipboard_header_edit).performClick()
        idle()
        assertEquals(View.GONE, panel.findViewById<View>(R.id.clipboard_header).visibility)
        assertEquals(View.VISIBLE, panel.findViewById<View>(R.id.clipboard_select_header).visibility)
        assertEquals("0 selected", panel.findViewById<TextView>(R.id.clipboard_select_count).text.toString())
        assertFalse(panel.findViewById<View>(R.id.clipboard_select_pin).isEnabled)
        assertFalse(panel.findViewById<View>(R.id.clipboard_select_delete).isEnabled)
        assertEquals(View.VISIBLE, cardFor("first clip").findViewById<View>(R.id.clipboard_entry_check).visibility)

        selectCard("first clip")
        assertEquals("", ShadowInputMethodService.text, "tapping a clip in select mode must not paste it")
        assertEquals("1 selected", panel.findViewById<TextView>(R.id.clipboard_select_count).text.toString())
        assertEquals(context.getString(R.string.clipboard_selected), stateDescription(cardFor("first clip")))
        assertEquals(context.getString(R.string.clipboard_not_selected), stateDescription(cardFor("second clip")))
        assertTrue(panel.findViewById<View>(R.id.clipboard_select_pin).isEnabled)
        assertTrue(panel.findViewById<View>(R.id.clipboard_select_delete).isEnabled)

        selectCard("second clip")
        assertEquals("2 selected", panel.findViewById<TextView>(R.id.clipboard_select_count).text.toString())
        selectCard("first clip")
        assertEquals("1 selected", panel.findViewById<TextView>(R.id.clipboard_select_count).text.toString())
        assertEquals(context.getString(R.string.clipboard_not_selected), stateDescription(cardFor("first clip")))

        panel.findViewById<View>(R.id.clipboard_select_exit).performClick()
        idle()
        assertEquals(View.VISIBLE, panel.findViewById<View>(R.id.clipboard_header).visibility)
        assertEquals(View.GONE, panel.findViewById<View>(R.id.clipboard_select_header).visibility)
        assertTrue(adapter().selectedIds.isEmpty())
        assertEquals(View.GONE, cardFor("first clip").findViewById<View>(R.id.clipboard_entry_check).visibility)
    }

    @Test
    fun selectModePinsAndUnpinsAllSelectedClips() {
        val unpinnedId = addTextClip("unpinned", offsetMillis = 3000)
        val otherId = addTextClip("other", offsetMillis = 2000)
        val pinnedId = addTextClip("pinned", pinned = true, offsetMillis = 1000)
        openClipboard()
        val panel = panel()
        val pinButton = panel.findViewById<View>(R.id.clipboard_select_pin)

        panel.findViewById<View>(R.id.clipboard_header_edit).performClick()
        idle()
        selectCard("unpinned")
        selectCard("pinned")
        assertEquals("2 selected", panel.findViewById<TextView>(R.id.clipboard_select_count).text.toString())
        assertEquals(context.getString(R.string.clipboard_pin_selected), pinButton.contentDescription)

        pinButton.performClick()
        idle()
        assertTrue(latinIME.clipboardHistoryManager.getHistoryEntryContent(unpinnedId)?.isPinned == true)
        assertTrue(latinIME.clipboardHistoryManager.getHistoryEntryContent(pinnedId)?.isPinned == true)
        assertFalse(latinIME.clipboardHistoryManager.getHistoryEntryContent(otherId)?.isPinned == true)
        assertEquals(context.getString(R.string.clipboard_unpin_selected), pinButton.contentDescription)

        pinButton.performClick()
        idle()
        assertFalse(latinIME.clipboardHistoryManager.getHistoryEntryContent(unpinnedId)?.isPinned == true)
        assertFalse(latinIME.clipboardHistoryManager.getHistoryEntryContent(pinnedId)?.isPinned == true)
        assertEquals(context.getString(R.string.clipboard_pin_selected), pinButton.contentDescription)
    }

    @Test
    fun selectModeDeletesPinnedAndUnpinnedSelectedClips() {
        val pinnedId = addTextClip("pinned", pinned = true, offsetMillis = 3000)
        val unpinnedId = addTextClip("unpinned", offsetMillis = 2000)
        addTextClip("kept", offsetMillis = 1000)
        openClipboard()
        val panel = panel()
        panel.findViewById<View>(R.id.clipboard_header_edit).performClick()
        idle()
        selectCard("pinned")
        selectCard("unpinned")

        panel.findViewById<View>(R.id.clipboard_select_delete).performClick()
        idle()
        assertEquals(1, latinIME.clipboardHistoryManager.getHistorySize())
        assertEquals("kept", latinIME.clipboardHistoryManager.getHistoryEntry(0)?.text)
        assertNull(latinIME.clipboardHistoryManager.getHistoryEntryContentOrNull(pinnedId))
        assertNull(latinIME.clipboardHistoryManager.getHistoryEntryContentOrNull(unpinnedId))
        assertEquals(View.VISIBLE, panel.findViewById<View>(R.id.clipboard_header).visibility)
        assertEquals(View.GONE, panel.findViewById<View>(R.id.clipboard_select_header).visibility)
    }

    @Test
    fun swipesAreOffInSelectModeAndStillBlockedForPinnedClips() {
        addTextClip("pinned", pinned = true, offsetMillis = 2000)
        addTextClip("unpinned", offsetMillis = 1000)
        openClipboard()
        val recycler = recycler()
        val manager = latinIME.clipboardHistoryManager
        val pinnedPos = (0 until manager.getHistorySize()).first { manager.getHistoryEntry(it)?.isPinned == true }
        val unpinnedPos = (0 until manager.getHistorySize()).first { manager.getHistoryEntry(it)?.isPinned == false }
        assertFalse(recycler.canSwipe(pinnedPos))
        assertTrue(recycler.canSwipe(unpinnedPos))

        panel().findViewById<View>(R.id.clipboard_header_edit).performClick()
        idle()
        assertFalse(recycler.canSwipe(unpinnedPos), "swipes must be off in select mode")

        panel().findViewById<View>(R.id.clipboard_select_exit).performClick()
        idle()
        assertTrue(recycler.canSwipe(unpinnedPos))
        assertFalse(recycler.canSwipe(pinnedPos))
    }

    @Test
    fun leavingClipboardLeavesSelectModeAndClearsSelection() {
        addTextClip("first")
        addTextClip("second", offsetMillis = 1000)
        openClipboard()
        panel().findViewById<View>(R.id.clipboard_header_edit).performClick()
        idle()
        selectCard("first")
        assertEquals("1 selected", panel().findViewById<TextView>(R.id.clipboard_select_count).text.toString())

        toggleClipboard()
        assertFalse(KeyboardSwitcher.getInstance().isShowingClipboardHistory)
        assertEquals(View.VISIBLE, panel().findViewById<View>(R.id.clipboard_header).visibility)
        assertEquals(View.GONE, panel().findViewById<View>(R.id.clipboard_select_header).visibility)

        openClipboard()
        assertEquals(View.VISIBLE, panel().findViewById<View>(R.id.clipboard_header).visibility)
        assertEquals(View.GONE, panel().findViewById<View>(R.id.clipboard_select_header).visibility)
        assertEquals("0 selected", panel().findViewById<TextView>(R.id.clipboard_select_count).text.toString())
        assertFalse(adapter().selectMode)
        assertTrue(adapter().selectedIds.isEmpty())
        assertNull(stateDescription(cardFor("first")))
        panel().findViewById<View>(R.id.clipboard_header_edit).performClick()
        idle()
        assertEquals(context.getString(R.string.clipboard_not_selected), stateDescription(cardFor("first")))
    }
}
