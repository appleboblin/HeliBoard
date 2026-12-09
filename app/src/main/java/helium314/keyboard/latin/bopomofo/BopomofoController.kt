// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.bopomofo

import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.InputStyle
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.RichInputConnection
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.StringUtils
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.settings.SettingsValues
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import helium314.keyboard.latin.suggestions.SuggestedWords
import helium314.keyboard.latin.suggestions.SuggestionStripViewAccessor
import helium314.keyboard.latin.utils.Log
import io.github.appleboblin.zhuyin.SessionEdit
import io.github.appleboblin.zhuyin.ZhuyinSession

/**
 * Owns the Bopomofo [ZhuyinSession] and draws its candidates in the
 * suggestion strip. [helium314.keyboard.latin.inputlogic.InputLogic] creates
 * one and calls it only while the current subtype's main layout is Bopomofo;
 * every other subtype keeps the normal English path.
 *
 * The session never touches the field. Every [SessionEdit] is applied here in
 * one batch: select the old composition, commit the edit's text, set the new
 * composing text, then place the field selection at
 * `compositionStart + commit.length + selection`.
 */
class BopomofoController(
    private val latinIME: LatinIME,
    private val connection: RichInputConnection,
    private val stripAccessor: SuggestionStripViewAccessor
) {
    private companion object {
        const val TAG = "BopomofoController"

        val ZHUYIN_SYMBOLS = setOf(
            'ㄅ', 'ㄆ', 'ㄇ', 'ㄈ', 'ㄉ', 'ㄊ', 'ㄋ', 'ㄌ',
            'ㄍ', 'ㄎ', 'ㄏ', 'ㄐ', 'ㄑ', 'ㄒ',
            'ㄓ', 'ㄔ', 'ㄕ', 'ㄖ', 'ㄗ', 'ㄘ', 'ㄙ',
            'ㄧ', 'ㄨ', 'ㄩ',
            'ㄚ', 'ㄛ', 'ㄜ', 'ㄝ', 'ㄞ', 'ㄟ', 'ㄠ', 'ㄡ',
            'ㄢ', 'ㄣ', 'ㄤ', 'ㄥ', 'ㄦ'
        )
        val TONE_CHARS = setOf('ˉ', '˙', 'ˊ', 'ˇ', 'ˋ')
    }

    private var session: ZhuyinSession? = null
    private var active = false

    /** Start of the current composition in the field, or -1 when none. */
    private var compositionStart = -1
    private var composingLength = 0

    /**
     * The last list this controller put in the strip. The identity lets
     * InputLogic and LatinIME tell a controller update from a dictionary one
     * while Bopomofo is active.
     */
    private var stripSuggestions: SuggestedWords = SuggestedWords.emptyInstance

    fun isActive(): Boolean = active

    fun isComposing(): Boolean = session?.composing?.isNotEmpty() == true

    fun ownsStripSuggestions(suggestedWords: SuggestedWords): Boolean =
        active && suggestedWords === stripSuggestions

    /** The list currently shown in the strip, for tests and the guards. */
    fun suggestions(): SuggestedWords = stripSuggestions

    fun startInput(settingsValues: SettingsValues) {
        active = RichInputMethodManager.getInstance().currentSubtype.mainLayoutName == "bopomofo"
        compositionStart = -1
        composingLength = 0
        if (!active) return

        val currentSession = try {
            val engine = BopomofoEngine.get(latinIME)
            session ?: ZhuyinSession(engine.lexicon, engine.store) { error ->
                Log.e(TAG, "Zhuyin store failed", error)
            }.also { session = it }
        } catch (error: Throwable) {
            // Keep the old raw-Zhuyin path usable instead of dropping keys.
            Log.e(TAG, "Cannot load the Zhuyin engine", error)
            active = false
            return
        }

        currentSession.personalized =
            settingsValues.mUsePersonalizedDicts && !settingsValues.mIncognitoModeEnabled
        currentSession.learning = currentSession.personalized
        currentSession.reset()
        showStrip(SuggestedWords.emptyInstance)
    }

    fun finishInput() {
        if (!active) return
        session?.let { current ->
            current.finish(learn = false)?.let(::applyEdit)
            current.reset()
        }
        compositionStart = -1
        composingLength = 0
        showStrip(SuggestedWords.emptyInstance)
        active = false
    }

    /**
     * Handles one key event. Returns true when the controller consumed it;
     * false lets InputLogic's usual path run. Before returning false with a
     * live composition, the composition is finished so a literal key replaces
     * the selected candidate rather than the field's composing span.
     */
    fun handleCodeInput(event: Event): Boolean {
        if (!active) return false
        val current = session ?: return false

        if (event.isFunctionalKeyEvent) {
            if (event.keyCode == KeyCode.DELETE) {
                val edit = current.backspace()
                if (edit != null) {
                    applyEdit(edit)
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
            finishBeforeLiteral()
            return false
        }

        val codePoint = event.codePoint
        val text = StringUtils.newSingleCodePointString(codePoint)
        if (text.length == 1 && (text[0] in ZHUYIN_SYMBOLS || text[0] in TONE_CHARS)) {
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
            updateStrip()
            return false
        }
        if (codePoint == Constants.CODE_ENTER) {
            // Enter converts: the highlighted candidate, or the raw reading when there is none.
            val edit = current.confirm()
            if (edit != null) {
                applyEdit(edit)
                updateStrip()
                return true
            }
            return false
        }

        finishBeforeLiteral()
        return false
    }

    /** Called for multi-character text input before InputLogic's normal path. */
    fun finishBeforeLiteral() {
        if (!active) return
        val current = session ?: return
        if (current.composing.isEmpty()) return
        current.finish()?.let(::applyEdit)
        updateStrip()
    }

    fun pickSuggestion(suggestionInfo: SuggestedWordInfo) {
        if (!active) return
        val current = session ?: return
        val index = stripSuggestions.indexOf(suggestionInfo)
        if (index < 0) return
        val edit = if (current.composing.isNotEmpty()) {
            current.pick(index)
        } else {
            current.pickNextWord(index)
        }
        applyEdit(edit)
        updateStrip()
    }

    /**
     * Reports a field selection to the session. Returns whether this was a
     * user move, matching InputLogic's return value. Selections inside the
     * composition move the session caret; leaving it commits the raw reading.
     */
    fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        composingSpanStart: Int,
        composingSpanEnd: Int
    ): Boolean {
        if (!active) return false
        if (connection.isBelatedExpectedUpdate(
                oldSelStart, newSelStart, oldSelEnd, newSelEnd,
                composingSpanStart, composingSpanEnd
            )
        ) {
            return false
        }

        val current = session ?: return false
        if (current.composing.isEmpty()) {
            current.forgetContext()
            compositionStart = newSelStart
            updateStrip()
            return true
        }

        val compositionEnd = compositionStart + composingLength
        val inside = newSelStart >= compositionStart && newSelEnd <= compositionEnd
        if (inside) {
            current.setSelection(newSelStart - compositionStart, newSelEnd - compositionStart)
            updateStrip()
        } else {
            // Leave the raw Zhuyin in the field, then honor the user's move.
            current.commitRaw()?.let(::applyEdit)
            connection.setSelection(newSelStart, newSelEnd)
            updateStrip()
        }
        return true
    }

    private fun applyEdit(edit: SessionEdit) {
        if (composingLength == 0) {
            // No reading is composing yet, so any composing span in the field belongs to
            // something else (for example resumed suggestions). Finishing it keeps its text
            // in the field: the first setComposingText below must not replace it.
            connection.finishComposingText()
        }
        if (compositionStart < 0) {
            val cursor = connection.expectedSelectionStart
            compositionStart = if (cursor >= 0) cursor else 0
        }

        connection.beginBatchEdit()
        if (composingLength > 0) {
            connection.setSelection(compositionStart, compositionStart + composingLength)
        }
        if (edit.commit.isNotEmpty()) {
            connection.commitText(edit.commit, 1)
        }
        if (edit.composing.isNotEmpty()) {
            connection.setComposingText(edit.composing, 1)
        } else if (edit.commit.isEmpty() && composingLength > 0) {
            // Backspace removed the last reading symbol: nothing is committed and nothing
            // stays composing, so the old reading itself must be removed from the field.
            connection.setComposingText("", 1)
        }
        val selectionBase = compositionStart + edit.commit.length
        connection.setSelection(
            selectionBase + edit.selectionStart,
            selectionBase + edit.selectionEnd
        )
        if (edit.composing.isEmpty()) {
            connection.finishComposingText()
        }
        connection.endBatchEdit()

        composingLength = edit.composing.length
        // A partial pick commits text in front of the rest of the reading, so the
        // composition now starts after that text.
        if (composingLength == 0) compositionStart = -1 else compositionStart += edit.commit.length
    }

    private fun updateStrip() {
        val current = session ?: return
        val entries = if (current.composing.isNotEmpty()) {
            current.candidates.map { it.text }
        } else {
            current.nextWords
        }.take(SuggestedWords.MAX_SUGGESTIONS)

        if (entries.isEmpty()) {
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
                SuggestedWords.NOT_A_SEQUENCE_NUMBER
            )
        )
    }

    private fun showStrip(suggestedWords: SuggestedWords) {
        stripSuggestions = suggestedWords
        stripAccessor.setSuggestions(suggestedWords)
    }
}
