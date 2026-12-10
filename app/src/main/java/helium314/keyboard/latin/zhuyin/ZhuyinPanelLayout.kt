// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

/**
 * Places the Zhuyin panel's candidates in its rows. Every cell is as wide as
 * its word, a word that does not fit in what is left of a row starts the next
 * one, and no more rows are returned than the keyboard has.
 */
object ZhuyinPanelLayout {
    /** One cell: the candidate's index in the session's list, and its width. */
    data class Cell(val index: Int, val width: Int)

    /**
     * @param widths each candidate's natural width, padding included
     * @param rowWidth the panel's width
     * @param rowCount the rows that fit in the keys' area
     * @param startIndex the first candidate the strip did not show
     * @param dividerWidth the divider between two cells
     * @return the rows, top to bottom, each holding its cells left to right
     */
    @JvmStatic
    @JvmOverloads
    fun fit(
        widths: IntArray,
        rowWidth: Int,
        rowCount: Int,
        startIndex: Int,
        dividerWidth: Int = 0
    ): List<List<Cell>> {
        if (rowWidth <= 0 || rowCount <= 0) return emptyList()
        val rows = ArrayList<List<Cell>>(rowCount)
        var row = ArrayList<Cell>()
        var used = 0
        var index = startIndex.coerceAtLeast(0)
        while (index < widths.size && rows.size < rowCount) {
            val width = widths[index].coerceIn(0, rowWidth)
            if (row.isNotEmpty()) {
                val needed = used + dividerWidth + width
                if (needed > rowWidth) {
                    rows.add(row)
                    row = ArrayList()
                    used = 0
                    continue
                }
                used = needed
            } else {
                used = width
            }
            row.add(Cell(index, width))
            index++
        }
        if (row.isNotEmpty() && rows.size < rowCount) rows.add(row)
        return rows
    }
}
