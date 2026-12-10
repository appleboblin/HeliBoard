// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

/**
 * Chooses which candidates fit in the Zhuyin strip's single row, and whether
 * the down arrow for the rest shows.
 */
object ZhuyinStripLayout {
    /** The candidates to show, and whether there are more after them. */
    data class Row(val startIndex: Int, val count: Int, val showArrow: Boolean)

    /**
     * @param widths each candidate's natural width, padding included
     * @param availableWidth the strip's width
     * @param dividerWidth the divider between two candidates
     * @param arrowWidth the down arrow's width, reserved only when it shows
     * @param selectedIndex the highlighted candidate, or a negative value for none
     */
    @JvmStatic
    fun fit(
        widths: IntArray,
        availableWidth: Int,
        dividerWidth: Int,
        arrowWidth: Int,
        selectedIndex: Int
    ): Row = TODO("filled in by the fix that follows these tests")
}
