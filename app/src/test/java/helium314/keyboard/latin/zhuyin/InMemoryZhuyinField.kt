// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

/**
 * A [ZhuyinField] for controller-only tests: commits go into a string at a cursor,
 * and finishing text that isn't Zhuyin's only counts, since the fixture has none.
 */
class InMemoryZhuyinField : ZhuyinField {
    var text = ""
        private set
    var cursor = 0
        private set
    var otherComposingEnded = 0
        private set

    fun setText(value: String) {
        text = value
        cursor = value.length
    }

    fun moveCursorBy(steps: Int) {
        cursor = (cursor + steps).coerceIn(0, text.length)
    }

    /** Simulates HeliBoard's delete at the cursor, which the controller leaves to it. */
    fun deleteBeforeCursor() {
        if (cursor == 0) return
        text = text.substring(0, cursor - 1) + text.substring(cursor)
        cursor--
    }

    override fun endOtherComposing() {
        otherComposingEnded++
    }

    override fun commit(text: String) {
        this.text = this.text.substring(0, cursor) + text + this.text.substring(cursor)
        cursor += text.length
    }

    override fun textBeforeCursor(maxChars: Int): CharSequence =
        text.substring((cursor - maxChars).coerceAtLeast(0), cursor)
}
