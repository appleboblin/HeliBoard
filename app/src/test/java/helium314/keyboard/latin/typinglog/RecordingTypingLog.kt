// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.typinglog

import java.io.OutputStream

/** Records typing-log calls in memory, for tests that check what the keyboard reports. */
class RecordingTypingLog : TypingLog {
    data class Commit(
        val timeMs: Long,
        val language: String,
        val typedText: String,
        val committedText: String,
        val contextBefore: String,
        val offered: List<String>,
        val predicted: List<String>,
        val usedIndex: Int
    )

    data class Letter(val timeMs: Long, val letter: String, val xOffset: Float, val yOffset: Float)

    data class Autocorrect(val timeMs: Long, val typedText: String, val correctedText: String)

    data class Undo(val timeMs: Long, val correctedText: String, val restoredText: String)

    data class Delete(val timeMs: Long, val count: Int, val kind: String)

    data class Pick(
        val timeMs: Long,
        val reading: String,
        val candidates: List<String>,
        val pickedIndex: Int,
        val pickedText: String,
        val partial: Boolean
    )

    val commits = mutableListOf<Commit>()
    val letters = mutableListOf<Letter>()
    val autocorrects = mutableListOf<Autocorrect>()
    val undos = mutableListOf<Undo>()
    val deletes = mutableListOf<Delete>()
    val picks = mutableListOf<Pick>()
    var clears = 0
        private set
    var exports = 0
        private set

    val isEmpty: Boolean
        get() = commits.isEmpty() && letters.isEmpty() && autocorrects.isEmpty() &&
            undos.isEmpty() && deletes.isEmpty() && picks.isEmpty()

    override fun recordCommit(
        timeMs: Long,
        language: String,
        typedText: String,
        committedText: String,
        contextBefore: String,
        offered: List<String>,
        predicted: List<String>,
        usedIndex: Int
    ) {
        commits += Commit(timeMs, language, typedText, committedText, contextBefore, offered, predicted, usedIndex)
    }

    override fun recordLetter(timeMs: Long, letter: String, xOffset: Float, yOffset: Float) {
        letters += Letter(timeMs, letter, xOffset, yOffset)
    }

    override fun recordAutocorrect(timeMs: Long, typedText: String, correctedText: String) {
        autocorrects += Autocorrect(timeMs, typedText, correctedText)
    }

    override fun recordUndo(timeMs: Long, correctedText: String, restoredText: String) {
        undos += Undo(timeMs, correctedText, restoredText)
    }

    override fun recordDelete(timeMs: Long, count: Int, kind: DeleteKind) {
        deletes += Delete(timeMs, count, kind.value)
    }

    override fun recordZhuyinPick(
        timeMs: Long,
        reading: String,
        candidates: List<String>,
        pickedIndex: Int,
        pickedText: String,
        partial: Boolean
    ) {
        picks += Pick(timeMs, reading, candidates, pickedIndex, pickedText, partial)
    }

    override fun clear() {
        clears++
        commits.clear()
        letters.clear()
        autocorrects.clear()
        undos.clear()
        deletes.clear()
        picks.clear()
    }

    override fun export(output: OutputStream, onFinished: () -> Unit) {
        exports++
        output.close()
        onFinished()
    }
}
