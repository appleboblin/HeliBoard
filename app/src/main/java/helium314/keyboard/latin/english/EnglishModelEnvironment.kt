// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.english

import helium314.keyboard.latin.common.InputPointers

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

    /** Whether the field currently has a word being composed. */
    fun isComposingWord(): Boolean

    /** Maps the current word's tap pointers into the model's layout. */
    fun mapTaps(pointers: InputPointers): List<ModelTapPoint>

    /** Whether HeliBoard's main dictionary or user history knows [word]. Called on the search worker. */
    fun isValidSuggestionWord(word: String): Boolean

    /** Called on a worker thread when model words for the current request are ready. */
    fun onEnglishModelWordsReady()
}
