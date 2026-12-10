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
     * @param forceArrow show the arrow even when the whole row fits, so the
     *        panel's column can always be opened and an open panel closed
     */
    @JvmStatic
    @JvmOverloads
    fun fit(
        widths: IntArray,
        availableWidth: Int,
        dividerWidth: Int,
        arrowWidth: Int,
        selectedIndex: Int,
        forceArrow: Boolean = false
    ): Row {
        if (widths.isEmpty()) return Row(0, 0, false)
        if (availableWidth <= 0) return Row(0, 1, widths.size > 1 || forceArrow)

        if (!forceArrow && fitFrom(widths, 0, availableWidth, dividerWidth) == widths.size) {
            return Row(0, widths.size, false)
        }
        val wordArea = wordsWidth(availableWidth, arrowWidth)
        if (selectedIndex < 0) {
            val count = fitFrom(widths, 0, wordArea, dividerWidth)
            return Row(0, count.coerceAtLeast(1), forceArrow || count < widths.size)
        }

        val selected = selectedIndex.coerceAtMost(widths.size - 1)
        if (selected == widths.size - 1 && !forceArrow) {
            // Nothing follows the selection, so the whole row is free.
            val (start, count) = windowEndingAt(widths, selected, availableWidth, dividerWidth)
            return Row(start, count, false)
        }

        val firstCount = fitFrom(widths, 0, wordArea, dividerWidth).coerceAtLeast(1)
        if (selected < firstCount) return Row(0, firstCount, true)

        // The selection has scrolled past the first row: end the row with it and
        // fill backwards with as many earlier candidates as fit.
        val (start, count) = windowEndingAt(widths, selected, wordArea, dividerWidth)
        return Row(start, count, true)
    }

    private fun wordsWidth(availableWidth: Int, arrowWidth: Int): Int =
        (availableWidth - arrowWidth).coerceAtLeast(1)

    private fun fitFrom(widths: IntArray, start: Int, width: Int, dividerWidth: Int): Int {
        var used = 0
        var count = 0
        while (start + count < widths.size) {
            val next = if (count == 0) {
                widths[start]
            } else {
                used + dividerWidth + widths[start + count]
            }
            if (count > 0 && next > width) break
            used = next
            count++
        }
        return count
    }

    private fun windowEndingAt(
        widths: IntArray,
        selected: Int,
        width: Int,
        dividerWidth: Int
    ): Pair<Int, Int> {
        var start = selected
        var used = widths[selected]
        while (start > 0) {
            val next = used + dividerWidth + widths[start - 1]
            if (next > width) break
            used = next
            start--
        }
        return start to (selected - start + 1)
    }
}
