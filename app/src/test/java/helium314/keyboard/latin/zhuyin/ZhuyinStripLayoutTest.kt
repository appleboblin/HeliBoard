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
        selectedIndex: Int = -1,
        forceArrow: Boolean = false
    ) = ZhuyinStripLayout.fit(
        widths, availableWidth, dividerWidth, arrowWidth, selectedIndex, forceArrow
    )

    @Test fun everyCandidateShowsWhenTheyAllFit() {
        val row = fit(intArrayOf(40, 50, 60), availableWidth = 300)

        assertEquals(0, row.startIndex)
        assertEquals(3, row.count)
        assertFalse(row.showArrow)
    }

    @Test fun onlyTheCandidatesThatFitShowAndTheArrowTakesTheRest() {
        // The full row fits four (166 <= 180), but the arrow takes 36, so only
        // three fit beside it (124 <= 144; a fourth needs 166).
        val row = fit(intArrayOf(40, 40, 40, 40, 40), availableWidth = 180, arrowWidth = 36)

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

        // Four cells of 40 fit in 180 with three 2-pixel dividers.
        assertEquals(10, row.startIndex + row.count)
        assertEquals(6, row.startIndex)
        assertEquals(4, row.count)
        assertFalse(row.showArrow)
    }

    @Test fun noCandidatesMeansNoRow() {
        val row = fit(IntArray(0))

        assertEquals(0, row.startIndex)
        assertEquals(0, row.count)
        assertFalse(row.showArrow)
    }

    @Test fun theArrowCanBeForcedToShowWhenEveryCandidateFits() {
        // The open panel needs its close button even though the row holds both.
        val row = fit(intArrayOf(40, 40), availableWidth = 300, forceArrow = true)

        assertEquals(0, row.startIndex)
        assertEquals(2, row.count)
        assertTrue(row.showArrow)
    }

    @Test fun aForcedArrowTakesItsRoomFromTheRow() {
        // 300 holds seven 40-pixel cells and their dividers; beside the 40-pixel
        // arrow only six fit, and the seventh moves to the panel.
        val row = fit(IntArray(7) { 40 }, availableWidth = 300, forceArrow = true)

        assertEquals(0, row.startIndex)
        assertEquals(6, row.count)
        assertTrue(row.showArrow)
    }
}
