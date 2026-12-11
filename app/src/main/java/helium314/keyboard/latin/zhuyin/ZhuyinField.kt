// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

/** The app's field, as the Zhuyin controller sees it. */
interface ZhuyinField {
    /**
     * Before a reading's first commit: ends any composing text that isn't Zhuyin's
     * (a half-typed Latin word, or a resumed-suggestions span), keeping its text
     * exactly as typed.
     */
    fun endOtherComposing()

    /** Commits text at the cursor, in one batch edit. */
    fun commit(text: String)

    /** Up to [maxChars] characters before the cursor, for the typing log's context. */
    fun textBeforeCursor(maxChars: Int): CharSequence
}
