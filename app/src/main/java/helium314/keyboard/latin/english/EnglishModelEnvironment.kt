// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.english

/**
 * What the model dictionary can ask the field and input path around it.
 *
 * This is the small seam between [ModelDictionary] and InputLogic, so tests
 * can supply a fake field without an InputConnection or a keyboard service.
 */
interface EnglishModelEnvironment {
    /** Up to [maxChars] characters before the cursor, or null if unavailable. */
    fun textBeforeCursor(maxChars: Int): CharSequence?

    /** Whether the active subtype is Zhuyin and its controller owns input. */
    fun isZhuyinActive(): Boolean

    /** Called on a worker thread when model words for the current request are ready. */
    fun onEnglishModelWordsReady()
}
