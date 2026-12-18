// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.typinglog

import java.io.OutputStream

/** What a logged deletion removed. */
enum class DeleteKind(val value: String) {
    /** Letters of the word being typed. */
    COMPOSING("composing"),
    /** Text before the cursor. */
    COMMITTED("committed"),
    /** A selected range. */
    SELECTION("selection"),
    /** A delete-word action, including the delete-key swipe. */
    WORD("word"),
    /** A Bopomofo symbol or tone removed from a Zhuyin reading before it commits. */
    ZHUYIN("zhuyin"),
}

/**
 * The opt-in typing log: one record per event, in both languages.
 *
 * Records are written off the main thread. [TypingLogs.forSettings] returns
 * [NoOpTypingLog] instead of a real log while the switch is off, in password
 * or non-general-text fields, with
 * [android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING], and
 * in incognito mode, so callers never have to repeat those checks.
 */
interface TypingLog {
    fun recordCommit(
        timeMs: Long,
        language: String,
        typedText: String,
        committedText: String,
        contextBefore: String,
        offered: List<String>,
        predicted: List<String>,
        usedIndex: Int
    )

    fun recordLetter(timeMs: Long, letter: String, xOffset: Float, yOffset: Float)

    fun recordAutocorrect(timeMs: Long, typedText: String, correctedText: String)

    fun recordUndo(timeMs: Long, correctedText: String, restoredText: String)

    /** Records a deletion by how many code points it removed, never the deleted text. */
    fun recordDelete(timeMs: Long, count: Int, kind: DeleteKind)

    fun recordZhuyinPick(
        timeMs: Long,
        reading: String,
        candidates: List<String>,
        pickedIndex: Int,
        pickedText: String,
        partial: Boolean
    )

    fun clear()

    fun export(output: OutputStream, onFinished: () -> Unit = {})
}

/** Does nothing: the log is off, or this field must not be recorded. */
object NoOpTypingLog : TypingLog {
    override fun recordCommit(
        timeMs: Long,
        language: String,
        typedText: String,
        committedText: String,
        contextBefore: String,
        offered: List<String>,
        predicted: List<String>,
        usedIndex: Int
    ) = Unit

    override fun recordLetter(timeMs: Long, letter: String, xOffset: Float, yOffset: Float) = Unit

    override fun recordAutocorrect(timeMs: Long, typedText: String, correctedText: String) = Unit

    override fun recordUndo(timeMs: Long, correctedText: String, restoredText: String) = Unit

    override fun recordDelete(timeMs: Long, count: Int, kind: DeleteKind) = Unit

    override fun recordZhuyinPick(
        timeMs: Long,
        reading: String,
        candidates: List<String>,
        pickedIndex: Int,
        pickedText: String,
        partial: Boolean
    ) = Unit

    override fun clear() = Unit

    override fun export(output: OutputStream, onFinished: () -> Unit) {
        output.close()
        onFinished()
    }
}
