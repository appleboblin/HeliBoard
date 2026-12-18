// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.FrameLayout
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.accessibility.KeyCodeDescriptionMapper
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.MainKeyboardView
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.InputStyle
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.StringUtils
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValues
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import helium314.keyboard.latin.suggestions.SuggestedWords
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.suggestions.SuggestionStripViewAccessor
import helium314.keyboard.latin.typinglog.DeleteKind
import helium314.keyboard.latin.typinglog.NoOpTypingLog
import helium314.keyboard.latin.typinglog.TypingLog
import helium314.keyboard.latin.utils.Log
import io.github.appleboblin.zhuyin.SessionEdit
import io.github.appleboblin.zhuyin.UserDictionaryStore
import io.github.appleboblin.zhuyin.ZhuyinSession

/**
 * Owns the Zhuyin [ZhuyinSession] and draws its candidates in the
 * suggestion strip. [helium314.keyboard.latin.inputlogic.InputLogic] creates
 * one and calls it only while the current subtype's main layout is Zhuyin;
 * every other subtype keeps the normal English path.
 *
 * From step 2 the field never holds composing text. Every [SessionEdit] is
 * applied through [ZhuyinField]: its `commit` reaches the field at the cursor,
 * and `composing` goes to the composition box above the strip. A partial pick
 * keeps the converted text in the composition box, and the pick that leaves no
 * reading commits the whole composition at once.
 */
class ZhuyinController(
    private val engineProvider: () -> ZhuyinEngine,
    private val field: ZhuyinField,
    private val stripAccessor: SuggestionStripViewAccessor,
    private val typingLogForSettings: (SettingsValues) -> TypingLog = { NoOpTypingLog }
) {
    private companion object {
        const val TAG = "ZhuyinController"

        val ZHUYIN_SYMBOLS = setOf(
            'ㄅ', 'ㄆ', 'ㄇ', 'ㄈ', 'ㄉ', 'ㄊ', 'ㄋ', 'ㄌ',
            'ㄍ', 'ㄎ', 'ㄏ', 'ㄐ', 'ㄑ', 'ㄒ',
            'ㄓ', 'ㄔ', 'ㄕ', 'ㄖ', 'ㄗ', 'ㄘ', 'ㄙ',
            'ㄧ', 'ㄨ', 'ㄩ',
            'ㄚ', 'ㄛ', 'ㄜ', 'ㄝ', 'ㄞ', 'ㄟ', 'ㄠ', 'ㄡ',
            'ㄢ', 'ㄣ', 'ㄤ', 'ㄥ', 'ㄦ'
        )
        val TONE_CHARS = setOf('ˉ', '˙', 'ˊ', 'ˇ', 'ˋ')
        val NEXT_WORD_PUNCTUATION = listOf("？", "！", "……", "～")
        const val SINGLE_CHARACTERS_LABEL = "單字"
    }

    private var session: ZhuyinSession? = null
    private var sessionStore: UserDictionaryStore? = null
    private var active = false

    /**
     * Whether a reading has been started in this composition. The first edit
     * after a commit finishes any composing span someone else left in the
     * field, so its text stays and [commitText] does not replace it.
     */
    private var readingStarted = false

    /**
     * Whether the next Backspace deletes into text this controller committed
     * last, so the commit's learning can be taken back before the deletion.
     * Set after a commit that may have learned, and cleared by anything else
     * that can put text in the field or move the caret (a literal, a
     * host-typed space or newline), by any cursor move, and by field lifecycle
     * events. The session drops its own record on those keys too; this flag
     * only says whether calling [ZhuyinSession.unlearnLastCommit] is right.
     */
    private var unlearnCommitOnBackspace = false

    /**
     * The last list this controller put in the strip. The identity lets
     * InputLogic and LatinIME tell a controller update from a dictionary one
     * while Zhuyin is active.
     */
    private var stripSuggestions: SuggestedWords = SuggestedWords.emptyInstance

    /**
     * The engine candidate shown first in the strip's 18-entry window. It moves once the
     * selected candidate is past that window, so Space never scrolls the highlight out of it.
     */
    private var candidateWindowStart = 0

    /** The composition box drawn over the app above the strip, once there is an input view. */
    private var compositionBox: ZhuyinCompositionView? = null
    private var currentInputView: View? = null
    private var compositionBoxLayoutListener: View.OnLayoutChangeListener? = null
    private var compositionBoxBoundsListener: View.OnLayoutChangeListener? = null
    private var editorView: EditText? = null
    private var editorScrollObserverListener: ViewTreeObserver.OnScrollChangedListener? = null
    private var editorLayoutListener: View.OnLayoutChangeListener? = null

    /**
     * Whether the candidate or next-word panel takes the keys' place. The panel
     * shows the entries after the strip's row, and the strip's arrow points up
     * and closes it. A commit that ends the composition leaves it open on the
     * committed word's next words, and it closes when nothing is left to show.
     */
    private var panelOpen = false
    private var panelView: ZhuyinPanelView? = null
    private var panelLayoutListener: View.OnLayoutChangeListener? = null

    /** The page the panel shows, from zero. Reset whenever its list changes. */
    private var panelPage = 0

    /** The reading syllable the panel's left column works on, from zero. */
    private var selectedSyllableIndex = 0

    /** Whether next words are narrowed to single characters, as the column's 單字 does. */
    private var nextWordsSingleCharactersOnly = false

    private data class PickedCandidate(
        val reading: String,
        val candidates: List<String>,
        val index: Int,
        val text: String
    )

    /** The reading and candidates the user is choosing from, before [index] is applied. */
    private fun pickedCandidate(current: ZhuyinSession, index: Int): PickedCandidate? {
        val candidates = current.candidates
        val candidate = candidates.getOrNull(index) ?: return null
        return PickedCandidate(
            reading = current.composing.substring(current.convertedLength),
            candidates = candidates.map { it.text },
            index = index,
            text = candidate.text
        )
    }

    /** The strip of the current input view, which the panel's arrow and list belong to. */
    private var stripView: SuggestionStripView? = null

    /**
     * Whether this field obscures what is typed, so the composition box must
     * not say the reading. Set from the field's input type when it starts.
     */
    private var obscureInput = false

    /** Called when Android creates or replaces the input view, so the box follows it. */
    fun onInputViewReplaced(view: View) {
        if (currentInputView !== view) {
            // A replaced input view means new colours (a theme or day/night change),
            // so the next box must be built with them.
            dropCompositionBox()
            dropPanel()
        }
        currentInputView = view
        attachPanel(view)
        if (!active) {
            closePanel()
            return
        }
        val current = session ?: return
        if (current.composing.isEmpty()) {
            hideComposition()
        } else {
            showComposition(
                SessionEdit(
                    "", current.composing, current.selectionStart, current.selectionEnd,
                    current.convertedLength
                )
            )
        }
        updateStrip()
    }

    fun isActive(): Boolean = active

    fun isComposing(): Boolean = session?.composing?.isNotEmpty() == true

    /** Whether the strip has a reading's candidates or next words to show. */
    fun hasStripContent(): Boolean =
        active && (isComposing() || stripSuggestions.isNotEmpty())

    fun ownsStripSuggestions(suggestedWords: SuggestedWords): Boolean =
        active && suggestedWords === stripSuggestions

    /** The list currently shown in the strip, for tests and the guards. */
    fun suggestions(): SuggestedWords = stripSuggestions

    /** A new field, or a restart with a different input type. */
    fun onFieldStarted(zhuyinOn: Boolean, settingsValues: SettingsValues) {
        unlearnCommitOnBackspace = false
        selectedSyllableIndex = 0
        nextWordsSingleCharactersOnly = false
        closePanel()
        if (session?.composing?.isNotEmpty() == true) {
            // Android does not send finish-input before a restart, so an open reading
            // must be committed here rather than dropped with the previous field.
            endField()
        }
        active = zhuyinOn
        readingStarted = false
        hideComposition()
        if (!active) return
        obscureInput = AccessibilityUtils.instance.shouldObscureInput(
            settingsValues.mInputAttributes.mInputType
        )

        val currentSession = try {
            sessionFor(engineProvider())
        } catch (error: Throwable) {
            // Keep the old raw-Zhuyin path usable instead of dropping keys.
            Log.e(TAG, "Cannot load the Zhuyin engine", error)
            active = false
            return
        }

        updatePrivacyFlags(settingsValues)
        currentSession.reset()
        showStrip(SuggestedWords.emptyInstance)
    }

    /**
     * The session for [engine]'s current store. A Settings backup or restore
     * replaces the store object, so a session built on the old one must be
     * rebuilt rather than keep using a closed store.
     */
    private fun sessionFor(engine: ZhuyinEngine): ZhuyinSession {
        val store = engine.store
        val existing = session
        if (existing != null && sessionStore === store) return existing
        return ZhuyinSession(engine.lexicon, store) { error ->
            Log.e(TAG, "Zhuyin store failed", error)
        }.also {
            session = it
            sessionStore = store
        }
    }

    /**
     * The same field restarted. A configuration change, such as a rotation, keeps the
     * reading; any other restart commits it and carries on with Zhuyin still on.
     */
    fun onFieldRestarted(configChange: Boolean) {
        unlearnCommitOnBackspace = false
        if (configChange || !active) return
        endField()
        // Returning from Settings can follow a backup or restore that replaced
        // the store under this controller, so pick the new one up.
        try {
            sessionFor(engineProvider())
        } catch (error: Throwable) {
            Log.e(TAG, "Cannot reload the Zhuyin engine", error)
        }
    }

    /**
     * The clipboard panel replaces the keys, so any candidate panel over them must
     * close instead of staying on top of the clip list.
     */
    fun onClipboardPanelOpened() {
        if (!active || !panelOpen) return
        closePanel()
        updateStrip()
    }

    /** The user left the field, or the subtype changed. */
    fun onFieldLeft() {
        if (!active) return
        endField()
        active = false
    }

    /**
     * The debug test field was cleared from outside the keyboard. Its Clear
     * button empties the field directly, so the reading and its candidates
     * must go without being committed.
     */
    fun onFieldCleared() {
        unlearnCommitOnBackspace = false
        if (!active) return
        session?.reset()
        readingStarted = false
        selectedSyllableIndex = 0
        nextWordsSingleCharactersOnly = false
        hideComposition()
        closePanel()
        showStrip(SuggestedWords.emptyInstance)
    }

    /** A space-bar or delete-key swipe is about to move the cursor. */
    fun onHostMovingCursor() {
        if (!active) return
        val current = session ?: return
        if (current.composing.isNotEmpty()) {
            val picked = pickedCandidate(current, current.selectedIndex)
            current.confirm()?.let { applyEdit(it, picked) }
        } else {
            current.forgetContext()
        }
        // The swipe moves the caret after this, so Backspace will not delete the commit.
        unlearnCommitOnBackspace = false
        updateStrip()
    }

    private fun endField() {
        session?.let { current ->
            val picked = if (current.composing.isNotEmpty()) {
                pickedCandidate(current, current.selectedIndex)
            } else {
                null
            }
            current.finish(learn = false)?.let { applyEdit(it, picked) }
            current.reset()
        }
        readingStarted = false
        unlearnCommitOnBackspace = false
        selectedSyllableIndex = 0
        nextWordsSingleCharactersOnly = false
        hideComposition()
        closePanel()
        showStrip(SuggestedWords.emptyInstance)
    }

    /**
     * Sets the session's personalized and learning flags from HeliBoard's
     * settings. The field start applies them here, and each key and pick reads
     * them again, so the toolbar's incognito key takes effect mid-field.
     * Returns whether the personalized flag changed, which may have reordered
     * the candidate list.
     */
    private fun updatePrivacyFlags(settingsValues: SettingsValues): Boolean {
        val current = session ?: return false
        val personalized =
            settingsValues.mUsePersonalizedDicts && !settingsValues.mIncognitoModeEnabled
        val learning = personalized && fieldWantsSuggestions(settingsValues)
        val changed = current.personalized != personalized
        val learningChanged = current.learning != learning
        current.personalized = personalized
        current.learning = learning
        if (changed || learningChanged) {
            // The session drops its own record when the flags change; a commit
            // made before turning private must not be unlearned after it.
            unlearnCommitOnBackspace = false
        }
        return changed
    }

    /**
     * Whether this field asks for suggestions: its input attributes allow them, or the
     * "Always show suggestions" setting overrides a field that asks for none. This is the
     * field half of English's [SettingsValues.needsToLookupSuggestions]; its suggestion and
     * autocorrect settings do not apply, because Zhuyin shows its candidates whatever they
     * say. Stored words still rank while learning is off.
     */
    private fun fieldWantsSuggestions(settingsValues: SettingsValues): Boolean {
        val attributes = settingsValues.mInputAttributes
        return attributes.mShouldShowSuggestions || settingsValues.mOverrideShowingSuggestions
    }

    /**
     * Handles one key event. Returns true when the controller consumed it;
     * false lets InputLogic's usual path run. Before returning false with a
     * live composition, the composition is finished so a literal key replaces
     * the selected candidate rather than the field's composing span.
     */
    fun handleCodeInput(event: Event): Boolean {
        if (!active) return false
        // The toolbar can turn incognito on or off mid-field; follow the
        // setting again so this key already uses it.
        updatePrivacyFlags(Settings.getValues())
        val current = session ?: return false

        if (event.isFunctionalKeyEvent) {
            if (event.keyCode == KeyCode.DELETE) {
                // The first Backspace after a commit deletes into the text it put
                // in the field, so take that commit's learning back before the
                // host deletes the character. Any other Backspace only edits the
                // composition or deletes something else.
                val unlearn = unlearnCommitOnBackspace && current.composing.isEmpty()
                unlearnCommitOnBackspace = false
                if (unlearn) {
                    current.unlearnLastCommit()
                    current.forgetContext()
                    updateStrip()
                    return false
                }
                val readingBefore = current.composing.substring(current.convertedLength)
                val edit = current.backspace()
                if (edit != null) {
                    applyEdit(edit)
                    val readingAfter = edit.composing.substring(edit.convertedLength)
                    val removed = readingBefore.codePointCount(0, readingBefore.length) -
                        readingAfter.codePointCount(0, readingAfter.length)
                    if (removed > 0) {
                        typingLogForSettings(Settings.getValues()).recordDelete(
                            System.currentTimeMillis(), removed, DeleteKind.ZHUYIN
                        )
                    }
                    updateStrip()
                    return true
                }
                current.forgetContext()
                updateStrip()
                return false
            }
            if (event.keyCode == KeyCode.SHIFT_ENTER) {
                // The deliberate raw commit: long-press Enter's 注音 key, or Shift+Enter on a
                // hardware keyboard. With nothing composing, it is a normal Shift+Enter.
                val edit = current.commitRaw()
                if (edit != null) {
                    applyEdit(edit)
                    updateStrip()
                    return true
                }
                return false
            }
            finishBeforeLiteral(clearNextWords = false)
            return false
        }

        val codePoint = event.codePoint
        val text = StringUtils.newSingleCodePointString(codePoint)
        if (text.length == 1 && (text[0] in ZHUYIN_SYMBOLS || text[0] in TONE_CHARS)) {
            // The key changes the session and drops its unlearn record.
            unlearnCommitOnBackspace = false
            val edit = current.type(text)
            if (edit != null) {
                applyEdit(edit)
                updateStrip()
            }
            // A lone tone is ignored by the engine, as in Dynamic; do not let
            // the literal tone character reach the field.
            return true
        }
        if (codePoint == Constants.CODE_SPACE) {
            val edit = current.space()
            if (edit != null) {
                applyEdit(edit)
                updateStrip()
                return true
            }
            // Nothing composing: the host types the literal space.
            unlearnCommitOnBackspace = false
            hideComposition()
            updateStrip()
            return false
        }
        if (codePoint == Constants.CODE_ENTER) {
            // Enter converts: the highlighted candidate, or the raw reading when there is none.
            val picked = if (current.composing.isNotEmpty()) {
                pickedCandidate(current, current.selectedIndex)
            } else {
                null
            }
            val edit = current.confirm()
            if (edit != null) {
                applyEdit(edit, picked)
                updateStrip()
                return true
            }
            // Nothing composing: the host types the newline or does the field's
            // action, and the next-word panel closes. The newline ends the
            // sentence, so its next words go too.
            unlearnCommitOnBackspace = false
            closePanel()
            updateStrip()
            return false
        }

        finishBeforeLiteral()
        return false
    }

    /**
     * Called before a literal (a symbol, digit or punctuation) and for multi-character
     * text input. [clearNextWords] is false for the functional keys, which finish a
     * reading but do not end the sentence the way a literal does.
     */
    @JvmOverloads
    fun finishBeforeLiteral(clearNextWords: Boolean = true) {
        if (!active) return
        val current = session ?: return
        if (current.composing.isEmpty() && !clearNextWords) return
        val picked = if (current.composing.isNotEmpty()) {
            pickedCandidate(current, current.selectedIndex)
        } else {
            null
        }
        current.finish()?.let { applyEdit(it, picked) }
        // A literal ends the sentence: next words of the committed word would describe
        // a context that the literal has left.
        if (clearNextWords) {
            current.forgetContext()
            // The host types the literal next, so Backspace deletes that, not the commit.
            unlearnCommitOnBackspace = false
        }
        updateStrip()
    }

    /**
     * Handles a user cursor move in the field. A reading in the box stays as it
     * is and commits at the new cursor. With nothing composing, the moved
     * cursor ends the next-word context, so the strip must not offer
     * continuations of a word that is no longer at the cursor.
     */
    fun onCursorMoved() {
        unlearnCommitOnBackspace = false
        if (!active) return
        val current = session ?: return
        if (current.composing.isNotEmpty()) {
            // While editing a clip the bubble follows the editor box's cursor.
            val inputView = currentInputView
            val box = compositionBox
            if (inputView != null && box != null) {
                positionCompositionBox(inputView, box)
                // The editor box may scroll or lay out after the cursor moves.
                box.post {
                    if (compositionBox === box) positionCompositionBox(inputView, box)
                }
            }
            return
        }
        current.forgetContext()
        updateStrip()
    }

    fun pickSuggestion(suggestionInfo: SuggestedWordInfo) {
        if (!active) return
        // A pick can be the moment a toolbar change takes effect. Re-reading the
        // flags may reorder or change the candidate list, so only then is the
        // tapped word matched by text. Otherwise the tap's position in the strip
        // is exact, even when two entries share the same text. Equal words make
        // equal SuggestedWordInfo values, so the tapped entry is found by identity.
        val flagsChanged = updatePrivacyFlags(Settings.getValues())
        val current = session ?: return
        val composing = current.composing.isNotEmpty()
        val tappedIndex = stripSuggestions.indexOfFirst { it === suggestionInfo }
        val nextWords = visibleNextWords(current)
        val nextWordIndices = visibleNextWordIndices(current)
        val index = when {
            composing && !flagsChanged -> {
                if (tappedIndex < 0) -1 else candidateWindowStart + tappedIndex
            }
            composing -> current.candidates.indexOfFirst { it.text == suggestionInfo.word }
            !flagsChanged -> nextWordIndices.getOrNull(tappedIndex) ?: -1
            else -> nextWordIndices.getOrNull(nextWords.indexOf(suggestionInfo.word)) ?: -1
        }
        if (index < 0) {
            updateStrip()
            return
        }
        val picked = if (composing) pickedCandidate(current, index) else null
        val offered = stripSuggestions.map { it.word }
        val edit = if (composing) {
            current.pick(index)
        } else {
            current.pickNextWord(index)
        }
        applyEdit(edit, picked, tappedIndex, offered)
        updateStrip()
    }

    /**
     * Applies one session edit. Only `commit` reaches the field, at its current
     * cursor; `composing` goes to the composition box and the field never gets a
     * composing span from the controller.
     */
    private fun applyEdit(
        edit: SessionEdit,
        picked: PickedCandidate? = null,
        usedIndex: Int = picked?.index ?: -1,
        offered: List<String> = stripSuggestions.map { it.word }
    ) {
        if (!readingStarted) {
            // No reading is in the box yet, so any composing span in the field belongs to
            // something else (for example resumed suggestions). Ending it keeps its text
            // in the field: the commit below must not replace it.
            field.endOtherComposing()
        }
        val settingsValues = Settings.getValues()
        val log = typingLogForSettings(settingsValues)
        if (picked != null) {
            log.recordZhuyinPick(
                System.currentTimeMillis(),
                picked.reading,
                picked.candidates,
                picked.index,
                picked.text,
                edit.commit.isEmpty()
            )
        }
        if (edit.commit.isNotEmpty()) {
            log.recordCommit(
                System.currentTimeMillis(),
                settingsValues.mLocale.toLanguageTag(),
                "",
                edit.commit,
                field.textBeforeCursor(20).toString(),
                offered,
                emptyList(),
                usedIndex
            )
            field.commit(edit.commit)
        }
        // Only a commit can leave text for the next Backspace to delete into it.
        // Nothing was learned in a private field or with learning off.
        unlearnCommitOnBackspace = edit.commit.isNotEmpty() && session?.learning == true
        readingStarted = edit.composing.isNotEmpty()
        // The reading changed, so the column starts again at the first syllable
        // that is not converted. 單字 belongs to the reading it was chosen for.
        selectedSyllableIndex = 0
        if (edit.composing.isNotEmpty()) nextWordsSingleCharactersOnly = false
        showComposition(edit)
    }

    private fun showComposition(edit: SessionEdit) {
        ZhuyinCompositionState.setComposition(edit.composing)
        val box = compositionBox() ?: return
        if (edit.composing.isEmpty()) {
            detachEditorListeners()
            box.hide()
        } else {
            val current = session
            val syllables = if (panelOpen && current != null) {
                syllableRanges(current)
            } else {
                emptyList()
            }
            box.show(
                edit.composing,
                edit.convertedLength,
                edit.selectionStart,
                edit.selectionEnd,
                obscureInput,
                syllables.getOrNull(selectedSyllableIndex),
                syllables,
                panelOpen
            )
        }
    }

    /** Redraws the box without a session edit, to move the highlight or end tapping. */
    private fun refreshCompositionBox() {
        val current = session ?: run {
            hideComposition()
            return
        }
        if (current.composing.isEmpty()) {
            hideComposition()
            return
        }
        showComposition(
            SessionEdit(
                "",
                current.composing,
                current.selectionStart,
                current.selectionEnd,
                current.convertedLength
            )
        )
    }

    /** Every syllable of the unconverted reading, as ranges in the composition. */
    private fun syllableRanges(current: ZhuyinSession): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var index = 0
        while (true) {
            val alternatives = current.alternativeReadings(index) ?: break
            ranges.add(alternatives.start until alternatives.end)
            index++
        }
        return ranges
    }

    private fun isSingleCharacter(value: String): Boolean =
        value.isNotEmpty() && value.codePointCount(0, value.length) == 1

    /** Next words as the strip and panel show them, after the column's 單字. */
    private fun visibleNextWords(current: ZhuyinSession): List<String> {
        val words = current.nextWords
        return if (nextWordsSingleCharactersOnly) {
            words.filter(::isSingleCharacter)
        } else {
            words
        }
    }

    /** The original next-word indices of [visibleNextWords], for picks. */
    private fun visibleNextWordIndices(current: ZhuyinSession): List<Int> {
        if (!nextWordsSingleCharactersOnly) return current.nextWords.indices.toList()
        return current.nextWords.indices.filter { isSingleCharacter(current.nextWords[it]) }
    }

    private fun hideComposition() {
        ZhuyinCompositionState.setComposition("")
        detachEditorListeners()
        compositionBox?.hide()
    }

    /**
     * Returns the composition box, attaching it to the current input view. It is a
     * child of the full-screen input view but is positioned above the keyboard frame,
     * so it draws over the app without changing the keyboard's height or touchable
     * region.
     */
    private fun compositionBox(): ZhuyinCompositionView? {
        val inputView = currentInputView as? ViewGroup ?: return null
        val box = compositionBox ?: ZhuyinCompositionView(inputView.context).also {
            it.onSyllableTapped = ::selectSyllable
            compositionBox = it
        }
        if (box.parent !== inputView) {
            val oldParent = box.parent as? ViewGroup
            compositionBoxLayoutListener?.let { oldParent?.removeOnLayoutChangeListener(it) }
            compositionBoxBoundsListener?.let { box.removeOnLayoutChangeListener(it) }
            oldParent?.removeView(box)
            inputView.clipChildren = false
            inputView.addView(
                box,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.START
                )
            )
            val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                positionCompositionBox(inputView, box)
            }
            compositionBoxLayoutListener = listener
            inputView.addOnLayoutChangeListener(listener)
            // The box's own width changes with the reading; keep it anchored after that layout too.
            val boundsListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                positionCompositionBox(inputView, box)
            }
            compositionBoxBoundsListener = boundsListener
            box.addOnLayoutChangeListener(boundsListener)
        }
        positionCompositionBox(inputView, box)
        return box
    }

    /**
     * Detaches and forgets the box, so the next one is created with the current
     * colours. A replaced input view means the theme or the day/night colours changed.
     */
    private fun dropCompositionBox() {
        val box = compositionBox ?: return
        val oldParent = box.parent as? ViewGroup
        compositionBoxLayoutListener?.let { oldParent?.removeOnLayoutChangeListener(it) }
        compositionBoxBoundsListener?.let { box.removeOnLayoutChangeListener(it) }
        detachEditorListeners()
        oldParent?.removeView(box)
        compositionBox = null
        compositionBoxLayoutListener = null
        compositionBoxBoundsListener = null
    }

    private fun attachEditorListeners(
        editText: EditText,
        inputView: View,
        box: ZhuyinCompositionView
    ) {
        if (editorView === editText && editorLayoutListener != null) return
        detachEditorListeners()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val scrollListener = View.OnScrollChangeListener { _, _, _, _, _ ->
                if (editorView === editText && compositionBox === box) {
                    positionCompositionBox(inputView, box)
                }
            }
            editText.setOnScrollChangeListener(scrollListener)
        } else {
            val scrollListener = ViewTreeObserver.OnScrollChangedListener {
                if (editorView === editText && compositionBox === box) {
                    positionCompositionBox(inputView, box)
                }
            }
            editText.viewTreeObserver.addOnScrollChangedListener(scrollListener)
            editorScrollObserverListener = scrollListener
        }
        val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (editorView === editText && compositionBox === box) {
                positionCompositionBox(inputView, box)
            }
        }
        editText.addOnLayoutChangeListener(layoutListener)
        editorView = editText
        editorLayoutListener = layoutListener
    }

    private fun detachEditorListeners() {
        val editText = editorView
        if (editText != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                editText.setOnScrollChangeListener(null)
            } else {
                editorScrollObserverListener?.let { listener ->
                    val observer = editText.viewTreeObserver
                    if (observer.isAlive) observer.removeOnScrollChangedListener(listener)
                }
            }
            editorLayoutListener?.let { editText.removeOnLayoutChangeListener(it) }
        }
        editorView = null
        editorScrollObserverListener = null
        editorLayoutListener = null
    }

    private fun positionCompositionBox(inputView: View, box: ZhuyinCompositionView) {
        val keyboardFrame = inputView.findViewById<View>(R.id.main_keyboard_frame) ?: return
        val editor = inputView.findViewById<View>(R.id.clipboard_edit_view)
        if (editor != null && editor.visibility == View.VISIBLE) {
            val editText = inputView.findViewById<EditText>(R.id.clipboard_edit_text)
            if (editText != null) {
                attachEditorListeners(editText, inputView, box)
                if (positionCompositionBoxAboveEditorCursor(inputView, keyboardFrame, editText, box)) {
                    return
                }
            } else {
                detachEditorListeners()
            }
        } else {
            detachEditorListeners()
        }
        val maxWidth = (inputView.width - keyboardFrame.left).coerceAtLeast(0)
        if (box.maxWidth != maxWidth) box.maxWidth = maxWidth
        // The box is laid out at the input view's bottom; move its bottom edge
        // to the keyboard frame's top (above the strip), with no gap.
        box.translationX = keyboardFrame.left.toFloat()
        box.translationY = (keyboardFrame.top - box.height - box.top).toFloat()
    }

    /**
     * While editing a clipboard clip, puts the box just above the editor box's
     * visible cursor line, centered on it and clamped to the input view. When
     * there is no room above the line inside the editor box, it goes just
     * below the line instead, so it never covers the editor header. Returns
     * false until the editor box has been laid out, when the caller falls back
     * to the place above the keyboard.
     */
    private fun positionCompositionBoxAboveEditorCursor(
        inputView: View,
        keyboardFrame: View,
        editText: EditText,
        box: ZhuyinCompositionView
    ): Boolean {
        val textLayout = editText.layout ?: return false
        if (editText.width <= 0 || editText.height <= 0) return false
        val maxWidth = (inputView.width - keyboardFrame.left).coerceAtLeast(0)
        if (box.maxWidth != maxWidth) box.maxWidth = maxWidth
        val length = editText.text?.length ?: 0
        val selection = if (editText.selectionEnd >= 0) editText.selectionEnd else editText.selectionStart
        val offset = selection.coerceIn(0, length)
        val line = textLayout.getLineForOffset(offset)
        val rect = Rect(0, 0, editText.width, editText.height)
        (inputView as ViewGroup).offsetDescendantRectToMyCoords(editText, rect)
        // offsetDescendantRectToMyCoords already subtracts the editor's scroll.
        val cursorX = rect.left + textLayout.getPrimaryHorizontal(offset) +
            editText.totalPaddingLeft
        val lineTop = rect.top + textLayout.getLineTop(line) +
            editText.totalPaddingTop
        val lineBottom = rect.top + textLayout.getLineBottom(line) +
            editText.totalPaddingTop
        val maxLeft = (inputView.width - box.width).coerceAtLeast(0).toFloat()
        val left = (cursorX - box.width / 2f).coerceIn(0f, maxLeft)
        val aboveTop = lineTop - box.height
        val top = if (aboveTop >= rect.top) {
            aboveTop.toFloat()
        } else {
            lineBottom.toFloat().coerceAtLeast(rect.top.toFloat())
        }
        box.translationX = left - box.left
        box.translationY = top - box.top
        return true
    }

    /**
     * Adds the candidate panel over the keys' area, or takes it along to a
     * rebuilt input view, and gives the strip the hooks the panel opens from.
     */
    private fun attachPanel(inputView: View) {
        val root = inputView as? ViewGroup ?: return
        val panel = panelView ?: ZhuyinPanelView(inputView.context).also {
            it.onPick = ::pickPanelEntry
            it.onBackspace = ::panelBackspace
            it.onEnter = ::panelEnter
            it.onPageUp = { turnPanelPage(-1) }
            it.onPageDown = { turnPanelPage(1) }
            it.onColumnPick = ::onColumnPick
            panelView = it
        }
        if (panel.parent !== root) {
            (panel.parent as? ViewGroup)?.removeView(panel)
            root.addView(
                panel,
                FrameLayout.LayoutParams(0, 0, Gravity.TOP or Gravity.START)
            )
        }
        if (panelLayoutListener == null) {
            val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                positionPanel()
            }
            panelLayoutListener = listener
            root.addOnLayoutChangeListener(listener)
        }
        positionPanel()

        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        if (strip !== stripView) {
            stripView = strip
            strip?.zhuyinMoreKeyListener = { onZhuyinArrow() }
            strip?.zhuyinListChangedListener = { onZhuyinListChanged() }
            strip?.setZhuyinPanelOpen(panelOpen)
        }
        if (panelOpen) {
            panel.visibility = View.VISIBLE
            hideKeys()
        }
    }

    /** Detaches the panel and the strip hooks, so a rebuilt input view gets fresh ones. */
    private fun dropPanel() {
        val root = currentInputView as? ViewGroup
        panelLayoutListener?.let { root?.removeOnLayoutChangeListener(it) }
        panelLayoutListener = null
        val panel = panelView
        (panel?.parent as? ViewGroup)?.removeView(panel)
        panelView = null
        stripView?.zhuyinMoreKeyListener = null
        stripView?.zhuyinListChangedListener = null
        stripView = null
    }

    /** Puts the panel exactly over the keys, leaving the toolbar and strip above it. */
    private fun positionPanel() {
        val inputView = currentInputView as? ViewGroup ?: return
        val panel = panelView ?: return
        val wrapper = inputView.findViewById<View>(R.id.keyboard_view_wrapper) ?: return
        if (wrapper.width <= 0 || wrapper.height <= 0) return
        val rect = Rect(0, 0, wrapper.width, wrapper.height)
        inputView.offsetDescendantRectToMyCoords(wrapper, rect)
        val params = panel.layoutParams as? FrameLayout.LayoutParams ?: return
        if (params.width == rect.width() && params.height == rect.height() &&
            panel.translationX == rect.left.toFloat() &&
            panel.translationY == rect.top.toFloat()
        ) {
            return
        }
        params.width = rect.width()
        params.height = rect.height()
        panel.layoutParams = params
        panel.translationX = rect.left.toFloat()
        panel.translationY = rect.top.toFloat()
    }

    /**
     * The strip's arrow. While a reading is open it toggles the candidate
     * panel; with next words it toggles the panel that continues them.
     */
    private fun onZhuyinArrow(): Boolean {
        if (!active) return false
        if (panelOpen) {
            closePanel()
            return true
        }
        val current = session ?: return false
        val composing = current.composing.isNotEmpty()
        val entries = if (composing) {
            current.candidates.map { it.text }
        } else {
            visibleNextWords(current)
        }
        if (entries.isEmpty()) return false
        // The strip always has the arrow for a reading or next words, so the
        // panel opens even when the strip holds everything: its column is still
        // there, with no grid left to continue.
        openPanel()
        return true
    }

    /** The strip laid itself out again, perhaps at a new width; continue it. */
    private fun onZhuyinListChanged() {
        if (panelOpen) refreshPanel()
    }

    private fun openPanel() {
        panelOpen = true
        panelPage = 0
        selectedSyllableIndex = 0
        // Making room for the arrow can move the last candidates into the strip
        // row; if nothing is left for the panel, stay on the keys.
        stripView?.setZhuyinPanelOpen(true)
        if (!panelOpen) return
        hideKeys()
        refreshPanel()
        refreshCompositionBox()
    }

    private fun closePanel() {
        val wasOpen = panelOpen
        panelOpen = false
        nextWordsSingleCharactersOnly = false
        panelView?.visibility = View.GONE
        stripView?.setZhuyinPanelOpen(false)
        if (wasOpen) {
            val keys = currentInputView?.findViewById<View>(R.id.keyboard_view)
            if (keys?.visibility == View.INVISIBLE) keys.visibility = View.VISIBLE
        }
        refreshCompositionBox()
    }

    /** Redraws the panel with the candidates or next words after the strip's current row. */
    private fun refreshPanel() {
        val panel = panelView ?: return
        if (!panelOpen) {
            panel.visibility = View.GONE
            return
        }
        val current = session
        if (!active || current == null) {
            closePanel()
            return
        }
        val composing = current.composing.isNotEmpty()
        val entries = if (composing) {
            current.candidates.map { it.text }
        } else {
            visibleNextWords(current)
        }
        val column = columnEntries(current, composing)
        // A reading keeps the panel open on its column even when the candidates
        // fit in the strip, so another reading or 單字 stays reachable.
        if (entries.isEmpty() && (!composing || column.isEmpty())) {
            closePanel()
            return
        }
        val start = panelStartIndex(composing, entries.size)
        if (start >= entries.size && composing && column.isEmpty()) {
            // Before the rebuilt strip has a width it lays everything out; wait
            // for its next layout instead of closing on that apparent list end.
            if ((stripView?.width ?: 0) > 0) closePanel()
            return
        }
        // When the strip holds every entry, the panel still opens on its
        // column; the grid has nothing left to continue.
        val pageStart = start
        val keyboard = (currentInputView?.findViewById<View>(R.id.keyboard_view)
            as? MainKeyboardView)?.keyboard
        val keyRows = keyboard?.sortedKeys?.map { it.y }?.distinct()?.size ?: 0
        val enterKey = keyboard?.sortedKeys?.firstOrNull { it.code == Constants.CODE_ENTER }
        val enterDescription = if (keyboard != null && enterKey != null) {
            KeyCodeDescriptionMapper.instance.getDescriptionForKey(
                panel.context, keyboard, enterKey, obscureInput
            ) ?: panel.context.getString(R.string.spoken_description_return)
        } else {
            panel.context.getString(R.string.spoken_description_return)
        }
        val enterLabel = if (enterKey == null) {
            panel.context.getString(R.string.label_enter_key)
        } else {
            enterKey.label
        }
        panel.visibility = View.VISIBLE
        panelPage = panel.update(
            ZhuyinPanelView.Content(
                words = entries,
                startIndex = pageStart,
                page = panelPage,
                rowCount = keyRows,
                rowHeight = keyboard?.mMostCommonKeyHeight ?: 0,
                topPadding = keyboard?.mTopPadding ?: 0,
                columnWidth = keyboard?.mMostCommonKeyWidth ?: 0,
                enterLabel = enterLabel,
                enterIconName = enterKey?.iconName,
                enterDescription = enterDescription,
                obscureInput = obscureInput,
                columnEntries = column
            )
        )
    }

    /** Turns the panel's page, clamped by what the view actually drew. */
    private fun turnPanelPage(delta: Int) {
        if (!active || !panelOpen) return
        val target = (panelPage + delta).coerceAtLeast(0)
        if (target == panelPage) return
        panelPage = target
        refreshPanel()
    }

    /** Feeds the panel's Backspace through the same path as the keys' Backspace. */
    private fun panelBackspace(repeatCount: Int) {
        if (!active || !panelOpen) return
        stripView?.inputZhuyinKey(KeyCode.DELETE, repeatCount)
    }

    /** Feeds the panel's Enter through the same path as the keys' Enter. */
    private fun panelEnter() {
        if (!active || !panelOpen) return
        stripView?.inputZhuyinKey(Constants.CODE_ENTER, 0)
    }

    /**
     * The entry the panel starts at: after the strip's window and its laid-out
     * row. Next words are passed to the strip from their start, so only the
     * candidates' window offset applies there.
     */
    private fun panelStartIndex(composing: Boolean, entryCount: Int): Int {
        val stripEnd = stripView?.firstSuggestionNotShown ?: 0
        val offset = if (composing) candidateWindowStart else 0
        return (offset + stripEnd).coerceIn(0, entryCount)
    }

    private fun pickPanelEntry(index: Int) {
        if (!active || !panelOpen) return
        val current = session ?: return
        val composing = current.composing.isNotEmpty()
        val entries = if (composing) current.candidates.map { it.text } else visibleNextWords(current)
        if (index !in entries.indices) {
            refreshPanel()
            return
        }
        val picked = if (composing) pickedCandidate(current, index) else null
        val edit = if (composing) {
            current.pick(index)
        } else {
            val originalIndex = visibleNextWordIndices(current).getOrNull(index) ?: return
            current.pickNextWord(originalIndex)
        }
        applyEdit(edit, picked, index, entries)
        updateStrip()
    }

    /** One entry of the panel's left column: a reading, 單字 or punctuation. */
    private fun columnEntries(
        current: ZhuyinSession,
        composing: Boolean
    ): List<ZhuyinColumnEntry> {
        if (!composing) {
            val entries = NEXT_WORD_PUNCTUATION.mapTo(mutableListOf()) {
                ZhuyinColumnEntry(it, ZhuyinColumnKind.PUNCTUATION)
            }
            entries.add(
                ZhuyinColumnEntry(
                    SINGLE_CHARACTERS_LABEL,
                    ZhuyinColumnKind.SINGLE_CHARACTERS,
                    nextWordsSingleCharactersOnly
                )
            )
            return entries
        }
        val alternatives = current.alternativeReadings(selectedSyllableIndex)
            ?: return emptyList()
        val chosen = current.chosenAlternative
        val entries = alternatives.readings.mapTo(mutableListOf()) { reading ->
            ZhuyinColumnEntry(
                reading,
                ZhuyinColumnKind.READING,
                chosen == reading
            )
        }
        entries.add(
            ZhuyinColumnEntry(
                SINGLE_CHARACTERS_LABEL,
                ZhuyinColumnKind.SINGLE_CHARACTERS,
                current.singleCharactersOnly
            )
        )
        return entries
    }

    private fun onColumnPick(index: Int) {
        if (!active || !panelOpen) return
        val current = session ?: return
        val composing = current.composing.isNotEmpty()
        val entries = columnEntries(current, composing)
        if (index !in entries.indices) return
        if (!composing) {
            if (index < NEXT_WORD_PUNCTUATION.size) {
                typePunctuation(NEXT_WORD_PUNCTUATION[index])
            } else {
                nextWordsSingleCharactersOnly = !nextWordsSingleCharactersOnly
                updateStrip()
                refreshPanel()
            }
            return
        }
        val alternatives = current.alternativeReadings(selectedSyllableIndex) ?: return
        if (index < alternatives.readings.size) {
            val reading = alternatives.readings[index]
            if (reading == current.chosenAlternative) {
                current.clearAlternative()
            } else {
                current.chooseAlternative(selectedSyllableIndex, reading)
            }
            updateStrip()
            refreshPanel()
            refreshCompositionBox()
        } else {
            current.singleCharactersOnly = !current.singleCharactersOnly
            updateStrip()
            refreshPanel()
            refreshCompositionBox()
        }
    }

    /** Types next-word punctuation straight into the field and ends the sentence. */
    private fun typePunctuation(punctuation: String) {
        val current = session ?: return
        if (current.composing.isNotEmpty()) current.finish()?.let(::applyEdit)
        if (!readingStarted) field.endOtherComposing()
        field.commit(punctuation)
        current.forgetContext()
        unlearnCommitOnBackspace = false
        readingStarted = false
        nextWordsSingleCharactersOnly = false
        hideComposition()
        updateStrip()
    }

    /** A tap on the reading box chooses the syllable the column works on. */
    private fun selectSyllable(index: Int) {
        if (!active || !panelOpen) return
        val current = session ?: return
        if (current.composing.isEmpty()) return
        val ranges = syllableRanges(current)
        if (index !in ranges.indices || index == selectedSyllableIndex) return
        selectedSyllableIndex = index
        // A reading chosen for the old syllable no longer applies.
        current.clearAlternative()
        updateStrip()
        refreshPanel()
        refreshCompositionBox()
    }

    private fun hideKeys() {
        val keys = currentInputView?.findViewById<View>(R.id.keyboard_view) ?: return
        if (keys.visibility == View.VISIBLE) keys.visibility = View.INVISIBLE
    }

    private fun updateStrip() {
        // The list is about to change, so the panel starts again at its best page.
        panelPage = 0
        val current = session ?: return
        val composing = current.composing.isNotEmpty()
        val allEntries = if (composing) {
            current.candidates.map { it.text }
        } else {
            visibleNextWords(current)
        }
        val selectedIndex = if (composing) current.selectedIndex else SuggestedWords.NOT_A_SELECTED_INDEX
        // The strip holds at most 18 entries; the row shows as many as fit and scrolls
        // to keep the selection visible. Keep the selected entry in the middle of the
        // window, so the entries after it stay there for the down arrow and Space.
        candidateWindowStart = if (selectedIndex >= 0 && allEntries.size > SuggestedWords.MAX_SUGGESTIONS) {
            (selectedIndex - SuggestedWords.MAX_SUGGESTIONS / 2)
                .coerceIn(0, allEntries.size - SuggestedWords.MAX_SUGGESTIONS)
        } else {
            0
        }
        val entries = allEntries.drop(candidateWindowStart).take(SuggestedWords.MAX_SUGGESTIONS)
        val selectedInWindow = if (
            composing && selectedIndex in candidateWindowStart until candidateWindowStart + entries.size
        ) {
            selectedIndex - candidateWindowStart
        } else {
            SuggestedWords.NOT_A_SELECTED_INDEX
        }
        // Candidates or next words past the strip's 18-entry window are the
        // panel's too, so the arrow must show even when the whole window fits
        // in the row.
        val windowEnd = if (composing) candidateWindowStart + entries.size else entries.size
        stripView?.setZhuyinHasEntries(entries.isNotEmpty())
        stripView?.setZhuyinHasMoreCandidates(windowEnd < allEntries.size)

        if (entries.isEmpty()) {
            candidateWindowStart = 0
            showStrip(SuggestedWords.emptyInstance)
            return
        }
        val infos = entries.map { word ->
            SuggestedWordInfo(
                word = word,
                prevWordsContext = "",
                score = SuggestedWordInfo.MAX_SCORE,
                kindAndFlags = SuggestedWordInfo.KIND_PREDICTION,
                sourceDict = Dictionary.DICTIONARY_HARDCODED,
                indexOfTouchPointOfSecondWord = SuggestedWordInfo.NOT_AN_INDEX,
                autoCommitFirstWordConfidence = SuggestedWordInfo.NOT_A_CONFIDENCE
            )
        }
        showStrip(
            SuggestedWords(
                infos,
                null,
                null,
                false,
                false,
                false,
                InputStyle.PREDICTION,
                SuggestedWords.NOT_A_SEQUENCE_NUMBER,
                selectedInWindow
            )
        )
    }

    private fun showStrip(suggestedWords: SuggestedWords) {
        stripSuggestions = suggestedWords
        stripAccessor.setSuggestions(suggestedWords)
    }
}
