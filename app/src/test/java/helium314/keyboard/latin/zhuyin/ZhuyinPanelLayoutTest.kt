// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ZhuyinPanelLayoutTest {
    private fun fit(
        widths: IntArray,
        rowWidth: Int = 300,
        rowCount: Int = 4,
        startIndex: Int = 0,
        dividerWidth: Int = 0
    ) = ZhuyinPanelLayout.fit(widths, rowWidth, rowCount, startIndex, dividerWidth)

    private fun List<List<ZhuyinPanelLayout.Cell>>.indices() = map { row -> row.map { it.index } }

    @Test fun rowsFillLeftToRightUntilTheWidthRunsOut() {
        val rows = fit(intArrayOf(30, 30, 30, 30, 30), rowWidth = 100)

        assertEquals(listOf(listOf(0, 1, 2), listOf(3, 4)), rows.indices())
    }

    @Test fun aWordThatDoesNotFitInWhatIsLeftStartsTheNextRow() {
        // 40 + 2 + 40 fits in 100; the third 40 does not, so it starts row two.
        val rows = fit(intArrayOf(40, 40, 40, 40, 40), rowWidth = 100, dividerWidth = 2)

        assertEquals(listOf(listOf(0, 1), listOf(2, 3), listOf(4)), rows.indices())
    }

    @Test fun aPhraseWiderThanTheRowTakesTheRowAlone() {
        val rows = fit(intArrayOf(500, 40, 40), rowWidth = 200)

        assertEquals(listOf(listOf(0), listOf(1, 2)), rows.indices())
        assertEquals(200, rows[0][0].width)
    }

    @Test fun everyCellKeepsTheWidthOfItsWord() {
        val rows = fit(intArrayOf(20, 50, 25), rowWidth = 100)

        assertEquals(listOf(20, 50, 25), rows[0].map { it.width })
    }

    @Test fun theLayoutStartsAtTheFirstCandidateTheStripDidNotShow() {
        val rows = fit(intArrayOf(10, 10, 10, 10, 10, 10), rowWidth = 100, startIndex = 4)

        assertEquals(listOf(listOf(4, 5)), rows.indices())
    }

    @Test fun differentScreenWidthsHoldDifferentNumbersOfCells() {
        val widths = intArrayOf(30, 30, 30, 30, 30, 30)

        assertEquals(2, fit(widths, rowWidth = 62).indices().first().size)
        assertEquals(4, fit(widths, rowWidth = 125).indices().first().size)
    }

    @Test fun onlyTheRowsThatFitOnTheScreenAreReturned() {
        val rows = fit(IntArray(20) { 20 }, rowWidth = 100, rowCount = 2)

        assertEquals(2, rows.size)
        assertEquals(listOf(listOf(0, 1, 2, 3, 4), listOf(5, 6, 7, 8, 9)), rows.indices())
    }

    @Test fun theLastRowCanBePartlyEmpty() {
        val rows = fit(intArrayOf(40, 40, 40), rowWidth = 100, rowCount = 4)

        assertEquals(2, rows.size)
        assertEquals(listOf(2), rows[1].map { it.index })
    }

    @Test fun thereAreNoRowsWithoutSpaceOrWords() {
        assertTrue(fit(IntArray(0)).isEmpty())
        assertTrue(fit(intArrayOf(10, 10), rowWidth = 0).isEmpty())
        assertTrue(fit(intArrayOf(10, 10), rowCount = 0).isEmpty())
    }

    @Test fun aStartPastTheEndLeavesNoRows() {
        assertTrue(fit(intArrayOf(10, 10), startIndex = 5).isEmpty())
    }
}
