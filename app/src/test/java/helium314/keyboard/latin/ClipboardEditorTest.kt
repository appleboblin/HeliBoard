// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.isVisible
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.clipboard.ClipboardAdapter
import helium314.keyboard.keyboard.clipboard.ClipboardEditorView
import helium314.keyboard.keyboard.clipboard.ClipboardHistoryRecyclerView
import helium314.keyboard.keyboard.clipboard.ClipboardHistoryView
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.database.Database
import helium314.keyboard.latin.dictionary.history.AutoCorrectUndoHistory
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.typinglog.RecordingTypingLog
import helium314.keyboard.latin.typinglog.TypingLogs
import helium314.keyboard.latin.common.LocaleUtils.constructLocale
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.mainLayoutNameOrQwerty
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.zhuyin.ZhuyinEngine
import io.github.appleboblin.zhuyin.InMemoryUserDictionaryStore
import io.github.appleboblin.zhuyin.ZhuyinLexicon
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowLocaleManagerCompat::class,
    ShadowInputMethodManager2::class,
    ShadowInputMethodService::class,
    ShadowHandler::class,
    ShadowFacilitator2::class,
])
class ClipboardEditorTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var latinIME: LatinIME
    private lateinit var inputView: View
    private var shownDecor: View? = null
    private val typingLog = RecordingTypingLog()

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
    }

    @Before
    fun setUp() {
        reset()
        context.prefs().edit { clear() }
        AutoCorrectUndoHistory.clear(context)
        ShadowFacilitator2.lastAddedWord = ""
        TypingLogs.instanceForTesting = typingLog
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
        AutoCorrectUndoHistory.clear(context)
        TypingLogs.resetForTesting()
        ZhuyinEngine.resetForTesting()
        SubtypeSettings.reloadEnabledSubtypes(context)
        ShadowInputMethodService.reset()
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

    private fun addImageClip(offsetMillis: Long = 0): Long {
        val dao = requireNotNull(ClipboardDao.getInstance(context))
        val timestamp = System.currentTimeMillis() - offsetMillis
        dao.insertNewEntry(timestamp, false, "image", "missing.png", listOf("image/png"), null)
        return requireNotNull(dao.getAll().firstOrNull { it.filename == "missing.png" }).id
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
    private fun manager() = latinIME.clipboardHistoryManager
    private fun editorOrNull() = inputView.findViewById<ClipboardEditorView>(R.id.clipboard_edit_view)
    private fun editor() = requireNotNull(editorOrNull())
    private fun editText() = inputView.findViewById<EditText>(R.id.clipboard_edit_text)

    private fun compositionBox(): TextView =
        assertNotNull(inputView.findViewWithTag("zhuyin_composition_box"))

    /** Lays the input view out at a phone-like width, so the box and editor box have real bounds. */
    private fun layoutInputView() {
        val width = 1080
        inputView.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.AT_MOST)
        )
        inputView.layout(0, 0, width, inputView.measuredHeight)
        idle()
    }

    private fun positionOf(text: String): Int {
        val manager = manager()
        return (0 until manager.getHistorySize()).first {
            manager.getHistoryEntry(it)?.text == text
        }
    }

    private fun editClipAt(position: Int) {
        val recycler = recycler()
        assertTrue(
            recycler.swipeDirections(position) and ItemTouchHelper.RIGHT != 0,
            "a text clip must allow a right swipe to edit"
        )
        recycler.performSwipe(position, ItemTouchHelper.RIGHT)
        idle()
        assertTrue(editor().isVisible, "right swipe on a text clip must open the editor")
    }

    private fun editClip(text: String) {
        editClipAt(positionOf(text))
    }

    private fun input(letters: String) {
        letters.forEach { char ->
            val keyboard = requireNotNull(KeyboardSwitcher.getInstance().keyboard) { "no keyboard" }
            val key = requireNotNull(
                keyboard.getKey(char.code)
                    ?: keyboard.getKey(char.lowercaseChar().code)
                    ?: keyboard.getKey(char.uppercaseChar().code)
            ) { "no key for $char" }
            val x = key.x + key.width / 4
            val y = key.y + key.height / 4
            latinIME.onEvent(Event.createSoftwareKeypressEvent(char.code, 0, x, y, false))
            idle()
        }
    }

    private fun delete() {
        latinIME.onEvent(
            Event.createSoftwareKeypressEvent(
                Event.NOT_A_CODE_POINT,
                KeyCode.DELETE,
                0,
                Constants.NOT_A_COORDINATE,
                Constants.NOT_A_COORDINATE,
                false
            )
        )
        idle()
    }

    private fun installZhuyinEngine() {
        val store = InMemoryUserDictionaryStore()
        val lexicon = object : ZhuyinLexicon {
            override fun candidates(reading: String): List<String>? =
                if (reading == "ㄋㄧˇ") listOf("你", "妳") else null
            override fun prefixCandidates(prefix: String, limit: Int): List<String> = emptyList()
            override fun isLegalBaseSyllable(syllable: String): Boolean = false
            override fun nextWords(previous: String): List<String> = emptyList()
        }
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(lexicon, store)
    }

    private fun switchToZhuyin() {
        val zhuyinSubtype = SubtypeSettings
            .getResourceSubtypesForLocale("zh-TW".constructLocale())
            .first { it.mainLayoutNameOrQwerty() == "zhuyin" }
        val englishSubtype = SubtypeSettings
            .getResourceSubtypesForLocale("en-US".constructLocale())
            .first { it.mainLayoutNameOrQwerty() == "qwerty" }
        SubtypeSettings.addEnabledSubtype(latinIME.prefs(), zhuyinSubtype)
        SubtypeSettings.setSelectedSubtype(latinIME.prefs(), zhuyinSubtype)
        // Switching away first keeps the subtype listener from skipping when the
        // singleton already named Zhuyin while this LatinIME has not started it.
        latinIME.switchToSubtype(englishSubtype)
        latinIME.switchToSubtype(zhuyinSubtype)
        idle()
    }

    private fun typeZhuyin(reading: String) {
        reading.forEach { symbol ->
            latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(symbol.code))
            idle()
        }
    }

    @Test
    fun rightSwipeOnTextClipOpensEditorAndKeepsClip() {
        addTextClip("first clip")
        openClipboard()
        editClip("first clip")

        assertEquals("first clip", editText().text.toString())
        assertEquals(editText().length(), editText().selectionStart)
        assertEquals(editText().length(), editText().selectionEnd)
        assertEquals("Edit clip", inputView.findViewById<TextView>(R.id.clipboard_edit_title).text.toString())
        assertEquals(1, manager().getHistorySize(), "editing must keep the clip in the list")
        assertFalse(panel().isVisible, "the editor replaces the clip list")
        assertTrue(inputView.findViewById<View>(R.id.keyboard_view).isVisible, "the normal keyboard shows below")
        listOf(R.id.clipboard_edit_cancel, R.id.clipboard_edit_save, R.id.clipboard_edit_text).forEach { id ->
            val view = inputView.findViewById<View>(id)
            assertFalse(view.contentDescription.isNullOrBlank(), "editor view $id must have a label")
        }
    }

    @Test
    fun rightSwipeOnPinnedClipOpensEditorAndLeftSwipeDoesNothing() {
        addTextClip("pinned", pinned = true)
        openClipboard()
        val position = positionOf("pinned")
        val recycler = recycler()
        assertEquals(0, recycler.swipeDirections(position) and ItemTouchHelper.LEFT)
        assertTrue(recycler.swipeDirections(position) and ItemTouchHelper.RIGHT != 0)

        recycler.performSwipe(position, ItemTouchHelper.LEFT)
        idle()
        assertEquals(1, manager().getHistorySize(), "left swipe on a pinned clip must not delete it")
        assertFalse(editorOrNull()?.isVisible == true)

        editClip("pinned")
        assertEquals("pinned", editText().text.toString())
        assertEquals(1, manager().getHistorySize())
    }

    @Test
    fun rightSwipeOnImageClipDoesNothing() {
        addTextClip("text", offsetMillis = 1000)
        addImageClip(offsetMillis = 2000)
        openClipboard()
        val recycler = recycler()
        val manager = manager()
        val imagePos = (0 until manager.getHistorySize()).first {
            manager.getHistoryEntry(it)?.filename != null
        }
        assertEquals(0, recycler.swipeDirections(imagePos) and ItemTouchHelper.RIGHT)
        assertTrue(recycler.swipeDirections(imagePos) and ItemTouchHelper.LEFT != 0)

        recycler.performSwipe(imagePos, ItemTouchHelper.RIGHT)
        idle()
        assertFalse(editorOrNull()?.isVisible == true, "right swipe on an image clip must not open the editor")
        assertEquals(2, manager.getHistorySize(), "the image clip stays in the list")
        assertTrue(panel().isVisible)
    }

    @Test
    fun leftSwipeStillDeletesUnpinnedClip() {
        addTextClip("delete me")
        openClipboard()
        val position = positionOf("delete me")
        recycler().performSwipe(position, ItemTouchHelper.LEFT)
        idle()
        assertEquals(0, manager().getHistorySize())
    }

    @Test
    fun saveReplacesTextKeepsPinAndPlaceAndDoesNotTouchClipboard() {
        val pinnedId = addTextClip("pinned clip", pinned = true, offsetMillis = 2000)
        val otherId = addTextClip("other clip", offsetMillis = 1000)
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("system", "system clipboard"))
        openClipboard()
        val beforeOrder = (0 until manager().getHistorySize()).map { manager().getHistoryEntry(it)?.id }
        val pinnedPosition = beforeOrder.indexOf(pinnedId)
        assertEquals(1, beforeOrder.indexOf(otherId))

        editClip("pinned clip")
        editText().setText("edited clip")
        inputView.findViewById<View>(R.id.clipboard_edit_save).performClick()
        idle()

        assertFalse(editor().isVisible, "save returns to the clip list")
        assertTrue(panel().isVisible)
        val entry = assertNotNull(manager().getHistoryEntryContentOrNull(pinnedId))
        assertEquals("edited clip", entry.text)
        assertTrue(entry.isPinned, "save must keep the pin")
        val afterOrder = (0 until manager().getHistorySize()).map { manager().getHistoryEntry(it)?.id }
        assertEquals(beforeOrder, afterOrder, "save must keep the clip's place in the list")
        assertEquals(pinnedPosition, afterOrder.indexOf(pinnedId))
        assertEquals(
            "system clipboard",
            clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString(),
            "save must not change the system clipboard"
        )
        assertEquals("edited clip", adapter().clipboardHistoryManager?.getHistoryEntry(pinnedPosition)?.text)
    }

    @Test
    fun savingEmptyTextKeepsTheOriginal() {
        addTextClip("original")
        openClipboard()
        editClip("original")
        editText().setText("")
        inputView.findViewById<View>(R.id.clipboard_edit_save).performClick()
        idle()

        assertFalse(editor().isVisible)
        assertEquals("original", manager().getHistoryEntry(0)?.text)
    }

    @Test
    fun cancelKeepsTheOriginal() {
        addTextClip("original")
        openClipboard()
        editClip("original")
        editText().setText("changed")
        inputView.findViewById<View>(R.id.clipboard_edit_cancel).performClick()
        idle()

        assertFalse(editor().isVisible)
        assertTrue(panel().isVisible)
        assertEquals("original", manager().getHistoryEntry(0)?.text)
    }

    @Test
    fun backKeyDropsTheEditAndKeepsTheOriginal() {
        addTextClip("original")
        openClipboard()
        editClip("original")
        editText().setText("changed")
        val down = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)
        assertTrue(latinIME.onKeyDown(KeyEvent.KEYCODE_BACK, down), "back must be consumed while editing")
        latinIME.onKeyUp(KeyEvent.KEYCODE_BACK, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        idle()

        assertFalse(editor().isVisible)
        assertEquals("original", manager().getHistoryEntry(0)?.text)
    }

    @Test
    fun hidingKeyboardDropsTheEditAndKeepsTheOriginal() {
        addTextClip("original")
        openClipboard()
        editClip("original")
        editText().setText("changed")
        inputView.visibility = View.GONE
        latinIME.mHandler.onFinishInputView(false)
        latinIME.onWindowHidden()
        idle()

        assertFalse(editor().isVisible)
        assertEquals("original", manager().getHistoryEntry(0)?.text)
        assertFalse(latinIME.isEditingClipboardClip)
    }

    @Test
    fun typingInEditorReachesTheBoxAndNotTheApp() {
        addTextClip("abc")
        openClipboard()
        editClip("abc")
        ShadowInputMethodService.reset()

        input("hi")

        assertEquals("abchi", editText().text.toString())
        assertEquals("", ShadowInputMethodService.text, "nothing may be typed into the app while editing")
    }

    @Test
    fun editingIsIncognitoForLearningAndTypingLog() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_TYPING_LOG_ENABLED, true) }
        addTextClip("clip")
        openClipboard()
        editClip("clip")
        ShadowFacilitator2.lastAddedWord = ""
        typingLog.clear()

        input("hello ")
        input("world ")
        delete()

        assertEquals("cliphello world", editText().text.toString())
        assertEquals("", ShadowInputMethodService.text)
        assertTrue(Settings.getValues().mIncognitoModeEnabled, "the editor field must be incognito")
        assertEquals("", ShadowFacilitator2.lastAddedWord, "typing in the editor must not be learned")
        assertTrue(typingLog.isEmpty, "typing in the editor must not be written to the typing log")

        inputView.findViewById<View>(R.id.clipboard_edit_save).performClick()
        idle()
        input("again ")
        assertEquals("again ", ShadowInputMethodService.text, "typing returns to the app after saving")
        assertTrue(
            ShadowFacilitator2.lastAddedWord.equals("again", ignoreCase = true),
            "the app field must learn again after editing"
        )
    }

    @Test
    fun editingDoesNotCountAutocorrectUndo() {
        addTextClip("clip")
        openClipboard()
        editClip("clip")
        val suggest = latinIME.mInputLogic.mSuggest
        repeat(3) { suggest.recordAutoCorrectUndo(Settings.getValues(), "teh", "the") }
        assertFalse(
            AutoCorrectUndoHistory(context).isBlocked("teh", "the"),
            "autocorrect undos in the editor must not be counted"
        )
        inputView.findViewById<View>(R.id.clipboard_edit_cancel).performClick()
        idle()
        repeat(3) { suggest.recordAutoCorrectUndo(Settings.getValues(), "teh", "the") }
        assertTrue(
            AutoCorrectUndoHistory(context).isBlocked("teh", "the"),
            "autocorrect undos in the app field must be counted again after editing"
        )
    }

    @Test
    fun typingZhuyinInEditorReachesTheBoxAndNotTheApp() {
        val store = InMemoryUserDictionaryStore()
        val lexicon = object : ZhuyinLexicon {
            override fun candidates(reading: String): List<String>? =
                if (reading == "ㄋㄧˇ") listOf("你", "妳") else null
            override fun prefixCandidates(prefix: String, limit: Int): List<String> = emptyList()
            override fun isLegalBaseSyllable(syllable: String): Boolean = false
            override fun nextWords(previous: String): List<String> = emptyList()
        }
        ZhuyinEngine.instanceForTesting = ZhuyinEngine.forTesting(lexicon, store)
        val zhuyinSubtype = SubtypeSettings
            .getResourceSubtypesForLocale("zh-TW".constructLocale())
            .first { it.mainLayoutNameOrQwerty() == "zhuyin" }
        latinIME.switchToSubtype(zhuyinSubtype)
        idle()
        latinIME.prefs().edit { putBoolean(Settings.PREF_TYPING_LOG_ENABLED, true) }
        addTextClip("clip ")
        openClipboard()
        editClip("clip ")
        typingLog.clear()

        "ㄋㄧˇ".forEach { symbol ->
            latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(symbol.code))
            idle()
        }
        val suggestions = latinIME.mInputLogic.mSuggestedWords
        assertTrue(suggestions.size > 0, "Zhuyin candidates must be offered while editing")
        val picked = suggestions.getWord(0)
        latinIME.pickSuggestionManually(suggestions.getInfo(0))
        idle()

        assertEquals("clip $picked", editText().text.toString())
        delete()
        assertEquals("clip ", editText().text.toString())
        assertEquals("", ShadowInputMethodService.text, "Zhuyin must type into the editor, not the app")
        assertTrue(typingLog.isEmpty, "Zhuyin picks and deletions in the editor must not be logged")
        assertEquals(0, store.learningEntryCount(), "Zhuyin must not learn from the editor")
    }

    @Test
    fun copyingInsideEditorDoesNotAddHistoryEntries() {
        addTextClip("clip text")
        openClipboard()
        editClip("clip text")
        editText().setText("edited secret")
        val before = manager().getHistorySize()

        latinIME.onEvent(
            Event.createSoftwareKeypressEvent(
                Event.NOT_A_CODE_POINT,
                KeyCode.CLIPBOARD_COPY_ALL,
                0,
                Constants.NOT_A_COORDINATE,
                Constants.NOT_A_COORDINATE,
                false
            )
        )
        latinIME.clipboardHistoryManager.onPrimaryClipChanged()
        idle()

        assertEquals(before, manager().getHistorySize(), "copying inside the editor must not add history entries")
        val primary = context.getSystemService(ClipboardManager::class.java).primaryClip
        assertEquals("edited secret", primary?.getItemAt(0)?.coerceToText(context)?.toString())
        assertEquals("clip text", manager().getHistoryEntry(0)?.text)
    }

    @Test
    fun rotatingWhileEditingDropsTheEditAndTypesIntoTheApp() {
        addTextClip("clip")
        openClipboard()
        editClip("clip")
        ShadowInputMethodService.reset()

        val configuration = Configuration(latinIME.resources.configuration).apply {
            orientation = if (orientation == Configuration.ORIENTATION_LANDSCAPE)
                Configuration.ORIENTATION_PORTRAIT else Configuration.ORIENTATION_LANDSCAPE
        }
        latinIME.onConfigurationChanged(configuration)
        idle()

        assertFalse(latinIME.isEditingClipboardClip, "rotation must cancel the edit")
        assertFalse(editorOrNull()?.isVisible == true, "rotation must close the editor")
        input("a")
        assertEquals("a", ShadowInputMethodService.text, "typing after rotation must reach the app field")
        assertEquals("clip", manager().getHistoryEntry(0)?.text)
    }

    @Test
    fun cursorMoveInEnglishTypesAndBackspacesAtTheCursor() {
        addTextClip("ab😀cd")
        openClipboard()
        editClip("ab😀cd")
        editText().setSelection(4)
        idle()
        assertEquals(
            4,
            latinIME.mInputLogic.mConnection.expectedSelectionStart,
            "moving the cursor in the box must update the connection's cursor"
        )

        input("x")
        assertEquals("ab😀xcd", editText().text.toString(), "typing must change the text at the moved cursor")
        delete()
        assertEquals("ab😀cd", editText().text.toString(), "backspace must delete at the moved cursor")
        delete()
        assertEquals("abcd", editText().text.toString(), "backspace must delete the whole emoji before the cursor")
    }

    @Test
    fun cursorMoveInZhuyinTypesAndBackspacesAtTheCursor() {
        installZhuyinEngine()
        switchToZhuyin()
        addTextClip("ab😀cd")
        openClipboard()
        editClip("ab😀cd")
        editText().setSelection(4)
        idle()

        typeZhuyin("ㄋㄧˇ")
        val suggestions = latinIME.mInputLogic.mSuggestedWords
        assertTrue(suggestions.size > 0, "Zhuyin candidates must be offered")
        latinIME.pickSuggestionManually(suggestions.getInfo(0))
        idle()
        assertEquals("ab😀你cd", editText().text.toString(), "Zhuyin must commit at the moved cursor")
        delete()
        assertEquals("ab😀cd", editText().text.toString(), "backspace must delete at the moved cursor")
        delete()
        assertEquals("abcd", editText().text.toString(), "backspace must delete the whole emoji before the cursor")
    }

    @Test
    fun appFieldSelectionUpdatesAreIgnoredWhileEditing() {
        addTextClip("abcd")
        openClipboard()
        editClip("abcd")
        editText().setSelection(2)
        idle()

        // Framework can still deliver the app field's selection while the editor is open.
        latinIME.onUpdateSelection(0, 0, 3, 3, -1, -1)
        idle()

        assertEquals(
            2,
            latinIME.mInputLogic.mConnection.expectedSelectionStart,
            "the app field's selection must not move the editor's cursor"
        )
        input("x")
        assertEquals("abxcd", editText().text.toString(), "typing must stay at the editor's cursor")
    }

    @Test
    fun openingClipboardClosesZhuyinCandidatePanel() {
        installZhuyinEngine()
        switchToZhuyin()
        addTextClip("clip")
        val strip = inputView.findViewById<View>(R.id.suggestion_strip_view)
        strip.measure(
            View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        strip.layout(0, 0, 240, strip.measuredHeight)
        typeZhuyin("ㄋㄧˇ")
        strip.measure(
            View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        strip.layout(0, 0, 240, strip.measuredHeight)
        val arrow = requireNotNull(inputView.findViewById<View>(R.id.zhuyin_more_key)) { "no Zhuyin arrow key" }
        arrow.performClick()
        idle()
        val panel = requireNotNull(inputView.findViewWithTag<View>("zhuyin_panel")) { "no Zhuyin panel" }
        assertTrue(panel.isVisible, "the candidate panel should be open")

        openClipboard()

        assertFalse(panel.isVisible, "opening the clipboard panel must close the Zhuyin candidate panel")
    }

    @Test
    fun restartingInputWhileEditingKeepsZhuyinComposing() {
        installZhuyinEngine()
        switchToZhuyin()
        addTextClip("clip")
        openClipboard()
        editClip("clip")

        val appEditorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        latinIME.onStartInput(appEditorInfo, true)
        latinIME.onStartInputView(appEditorInfo, true)
        idle()
        assertFalse(latinIME.isEditingClipboardClip, "restarting input must cancel the edit")

        typeZhuyin("ㄋㄧˇ")
        val suggestions = latinIME.mInputLogic.mSuggestedWords
        assertTrue(suggestions.size > 0, "Zhuyin must compose with candidates after the restart")
        latinIME.pickSuggestionManually(suggestions.getInfo(0))
        idle()
        assertEquals("你", ShadowInputMethodService.text)
    }

    private fun assertBubbleAboveCursorLine(edit: EditText, box: TextView) {
        val layout = assertNotNull(edit.layout, "the editor box must be laid out")
        val textLength = edit.text.length
        val offset = edit.selectionEnd.coerceIn(0, textLength)
        val line = layout.getLineForOffset(offset)
        val rect = Rect(0, 0, edit.width, edit.height)
        (inputView as ViewGroup).offsetDescendantRectToMyCoords(edit, rect)
        val lineTop = rect.top + layout.getLineTop(line) + edit.totalPaddingTop
        val cursorX = rect.left + layout.getPrimaryHorizontal(offset) + edit.totalPaddingLeft
        val left = box.left + box.translationX
        val bottom = box.bottom + box.translationY
        assertTrue(
            abs(bottom - lineTop) <= 1f,
            "the bubble bottom ($bottom) must sit just above the visible cursor line ($lineTop)"
        )
        assertTrue(
            abs(left + box.width / 2f - cursorX) <= 1f,
            "the bubble center (${left + box.width / 2f}) must sit above the visible cursor ($cursorX)"
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun zhuyinBubbleSitsAboveEditorCursorAtEndAndMiddle() {
        installZhuyinEngine()
        switchToZhuyin()
        val text = "abcdefghijklmnop\nqrstuvwxyz\n1234567890\nabcdefghij"
        addTextClip(text)
        openClipboard()
        editClip(text)
        layoutInputView()

        typeZhuyin("ㄋㄧˇ")
        layoutInputView()
        val box = compositionBox()
        assertTrue(box.isVisible, "the reading bubble must show while editing")
        assertEquals("ㄋㄧˇ", box.text.toString())
        val edit = editText()
        val layout = assertNotNull(edit.layout, "the editor box must be laid out")

        fun assertBubbleAboveCursor() {
            val textLength = edit.text.length
            val offset = edit.selectionEnd.coerceIn(0, textLength)
            val line = layout.getLineForOffset(offset)
            val rect = Rect(0, 0, edit.width, edit.height)
            (inputView as ViewGroup).offsetDescendantRectToMyCoords(edit, rect)
            val cursorX = rect.left + layout.getPrimaryHorizontal(offset) + edit.totalPaddingLeft
            val cursorTop = rect.top + layout.getLineTop(line) + edit.totalPaddingTop
            val left = box.left + box.translationX
            val bottom = box.bottom + box.translationY
            val centerX = left + box.width / 2f
            assertTrue(
                abs(bottom - cursorTop) <= 1f,
                "the bubble bottom ($bottom) must sit just above the editor cursor top ($cursorTop)"
            )
            assertTrue(
                abs(centerX - cursorX) <= 1f,
                "the bubble center ($centerX) must sit above the editor cursor ($cursorX)"
            )
        }

        assertBubbleAboveCursor()
        val endLeft = box.left + box.translationX

        edit.setSelection(32)
        idle()
        assertTrue(box.isVisible, "moving the cursor must keep the reading bubble open")
        assertBubbleAboveCursor()
        assertTrue(
            abs((box.left + box.translationX) - endLeft) > 1f,
            "moving the cursor to the middle must move the bubble with it"
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w411dp-h891dp-mdpi")
    @Test
    fun zhuyinBubbleFollowsEditorScrollWhenCursorMovesToEndOfLongClip() {
        installZhuyinEngine()
        switchToZhuyin()
        val longText = (1..60).joinToString(" ") { "word$it" }
        addTextClip(longText)
        openClipboard()
        editClip(longText)
        layoutInputView()
        val edit = editText()
        edit.setSelection(0)
        idle()
        layoutInputView()

        typeZhuyin("ㄋㄧˇ")
        layoutInputView()
        val box = compositionBox()
        assertTrue(box.isVisible, "the reading bubble must show while editing")
        val layout = assertNotNull(edit.layout, "the editor box must be laid out")

        edit.setSelection(longText.length)
        idle()
        assertTrue(edit.scrollY > 0, "moving the cursor to the end of a long clip must scroll the box")
        assertTrue(box.isVisible, "scrolling the editor box must keep the reading bubble open")
        assertBubbleAboveCursorLine(edit, box)
        val visibleLine = layout.getLineForOffset(edit.selectionEnd)
        assertTrue(visibleLine > layout.lineCount - 3, "the cursor must be on a late line")
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun zhuyinBubbleSitsBelowFirstLineClearOfHeaderAndCancelStillWorks() {
        installZhuyinEngine()
        switchToZhuyin()
        addTextClip("abcdefghijklmnop")
        openClipboard()
        editClip("abcdefghijklmnop")
        layoutInputView()
        val edit = editText()
        edit.setSelection(0)
        idle()
        layoutInputView()

        typeZhuyin("ㄋㄧˇ")
        layoutInputView()
        val box = compositionBox()
        assertTrue(box.isVisible, "the reading bubble must show while editing")
        val layout = assertNotNull(edit.layout, "the editor box must be laid out")
        val rect = Rect(0, 0, edit.width, edit.height)
        (inputView as ViewGroup).offsetDescendantRectToMyCoords(edit, rect)
        val lineBottom = (rect.top + layout.getLineBottom(0) + edit.totalPaddingTop).toFloat()
        val boxTop = box.top + box.translationY
        val boxBottom = box.bottom + box.translationY
        assertTrue(
            boxTop >= lineBottom - 1f,
            "on the first line the bubble top ($boxTop) must sit below the cursor line ($lineBottom)"
        )
        val header = inputView.findViewById<View>(R.id.clipboard_edit_header)
        val headerRect = Rect(0, 0, header.width, header.height)
        (inputView as ViewGroup).offsetDescendantRectToMyCoords(header, headerRect)
        assertTrue(
            boxTop >= headerRect.bottom - 0.5f,
            "the bubble top ($boxTop) must stay clear of the header bottom (${headerRect.bottom})"
        )
        val cancel = inputView.findViewById<View>(R.id.clipboard_edit_cancel)
        val cancelRect = Rect(0, 0, cancel.width, cancel.height)
        (inputView as ViewGroup).offsetDescendantRectToMyCoords(cancel, cancelRect)
        val tapX = cancelRect.exactCenterX()
        val tapY = cancelRect.exactCenterY()
        assertFalse(
            tapX >= box.left + box.translationX && tapX <= box.left + box.translationX + box.width &&
                tapY >= boxTop && tapY <= boxBottom,
            "the bubble must not cover Cancel"
        )
        val downTime = SystemClock.uptimeMillis()
        inputView.dispatchTouchEvent(
            MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, tapX, tapY, 0)
        )
        inputView.dispatchTouchEvent(
            MotionEvent.obtain(downTime, downTime + 10, MotionEvent.ACTION_UP, tapX, tapY, 0)
        )
        idle()
        assertFalse(latinIME.isEditingClipboardClip, "a tap on Cancel must still cancel the edit")
        assertFalse(editorOrNull()?.isVisible == true, "a tap on Cancel must close the editor")
        assertEquals("abcdefghijklmnop", manager().getHistoryEntry(0)?.text)
    }

    @Test
    fun appFieldReadingBubbleStaysFlushWithKeyboardTopLeft() {
        installZhuyinEngine()
        switchToZhuyin()
        layoutInputView()
        typeZhuyin("ㄋㄧˇ")
        layoutInputView()
        val box = compositionBox()
        assertTrue(box.isVisible, "the reading bubble must show in the app field")
        val frame = inputView.findViewById<View>(R.id.main_keyboard_frame)
        assertEquals(
            frame.left.toFloat(),
            box.left + box.translationX,
            0.5f,
            "in an app field the bubble must stay at the keyboard frame's left edge"
        )
        assertEquals(
            frame.top - box.height.toFloat(),
            box.top + box.translationY,
            0.5f,
            "in an app field the bubble must stay flush with the keyboard frame's top"
        )
    }
}
