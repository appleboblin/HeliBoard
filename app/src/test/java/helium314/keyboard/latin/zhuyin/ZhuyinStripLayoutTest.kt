// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ZhuyinStripLayoutTest {
    private fun fit(
        widths: IntArray,
        availableWidth: Int = 300,
        dividerWidth: Int = 2,
        arrowWidth: Int = 40,
        selectedIndex: Int = -1
    ) = ZhuyinStripLayout.fit(widths, availableWidth, dividerWidth, arrowWidth, selectedIndex)

    @Test fun everyCandidateShowsWhenTheyAllFit() {
        val row = fit(intArrayOf(40, 50, 60), availableWidth = 300)

        assertEquals(0, row.startIndex)
        assertEquals(3, row.count)
        assertFalse(row.showArrow)
    }

    @Test fun onlyTheCandidatesThatFitShowAndTheArrowTakesTheRest() {
        // 180 - 36 = 144 for words: 40+2+40+2+40 = 124 fits, a fourth needs 166.
        val row = fit(intArrayOf(40, 40, 40, 40), availableWidth = 180, arrowWidth = 36)

        assertEquals(0, row.startIndex)
        assertEquals(3, row.count)
        assertTrue(row.showArrow)
    }

    @Test fun aPhraseWiderThanTheRowTakesItAlone() {
        val row = fit(intArrayOf(500, 40, 40), availableWidth = 200, arrowWidth = 40)

        assertEquals(0, row.startIndex)
        assertEquals(1, row.count)
        assertTrue(row.showArrow)
    }

    @Test fun theLastCandidateHasNoArrowAfterIt() {
        val row = fit(intArrayOf(40, 500), availableWidth = 200, selectedIndex = 1)

        assertEquals(1, row.startIndex)
        assertEquals(1, row.count)
        assertFalse(row.showArrow)
    }

    @Test fun scrollingKeepsTheSelectedCandidateVisibleWithMoreAfterIt() {
        val row = fit(IntArray(10) { 40 }, availableWidth = 180, arrowWidth = 36, selectedIndex = 6)

        assertTrue(row.startIndex <= 6)
        assertTrue(row.startIndex + row.count > 6)
        assertEquals(6, row.startIndex + row.count - 1)
        assertTrue(row.showArrow)
    }

    @Test fun theSelectedLastCandidateFillsBackwardsWithoutAnArrow() {
        val row = fit(IntArray(10) { 40 }, availableWidth = 180, selectedIndex = 9)

        assertEquals(10, row.startIndex + row.count)
        assertEquals(5, row.startIndex)
        assertFalse(row.showArrow)
    }

    @Test fun noCandidatesMeansNoRow() {
        val row = fit(IntArray(0))

        assertEquals(0, row.startIndex)
        assertEquals(0, row.count)
        assertFalse(row.showArrow)
    }
}
