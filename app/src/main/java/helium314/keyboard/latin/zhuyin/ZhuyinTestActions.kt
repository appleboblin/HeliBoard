// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

/**
 * The debug test field's way into the running keyboard. The field lives in
 * the settings activity, in the same process as the input method, and its
 * Clear button empties the field directly; this drops the composition the
 * field never held.
 */
object ZhuyinTestActions {
    /** Set by the running input method, null before it is created and after it is destroyed. */
    @Volatile
    var clearComposition: Runnable? = null
}
