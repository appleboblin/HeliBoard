// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.model

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class QwertyTapBlendTest {
    private val tokenIds = IntArray(26) { 100 + it }

    @Test fun layoutCentresMatchQwertyToml() {
        assertEquals(4.0f, QwertyTapBlend.centerX('f'))
        assertEquals(1.5f, QwertyTapBlend.centerY('f'))
        assertEquals(1.0f, QwertyTapBlend.centerX('a'))
        assertEquals(1.5f, QwertyTapBlend.centerY('a'))
        assertEquals(0.5f, QwertyTapBlend.centerX('q'))
        assertEquals(0.5f, QwertyTapBlend.centerY('q'))
        assertEquals(8.0f, QwertyTapBlend.centerX('m'))
        assertEquals(2.5f, QwertyTapBlend.centerY('m'))
    }

    @Test fun tapThirtiethOfAKeyRightOfFBlendsNearestFourLetters() {
        val tap = QwertyTapBlend.blend(4.3f, 1.5f, tokenIds)

        // f (4.0, 1.5), g (5.0, 1.5), t (4.5, 0.5), c (4.0, 2.5).
        assertContentEquals(
            intArrayOf(tokenIds['f' - 'a'], tokenIds['g' - 'a'], tokenIds['t' - 'a'], tokenIds['c' - 'a']),
            tap.letterIds,
        )
        val expectedWeights = floatArrayOf(0.41238125f, 0.27642742f, 0.15948474f, 0.15170658f)
        for (index in expectedWeights.indices) {
            assertEquals(expectedWeights[index], tap.weights[index], 1e-6f)
        }
        assertEquals(1.0f, tap.weights.sum(), 1e-6f)
    }

    @Test fun centreOfAKeyPutsThatLetterFirst() {
        for (letter in 'a'..'z') {
            val tap = QwertyTapBlend.blend(
                QwertyTapBlend.centerX(letter),
                QwertyTapBlend.centerY(letter),
                tokenIds,
            )
            assertEquals(
                tokenIds[letter - 'a'],
                tap.letterIds[0],
                "the centre of $letter did not blend to $letter first",
            )
            assertTrue(tap.weights[0] > tap.weights[1], "the nearest letter must have the highest weight")
            assertTrue(tap.weights.all { it > 0f })
            assertEquals(1.0f, tap.weights.sum(), 1e-6f)
        }
    }

    @Test fun equalDistancesBreakTiesByLetterOrder() {
        // At (1.0, 1.0), a is nearest, q and w tie at 0.5, and s is fourth.
        val tap = QwertyTapBlend.blend(1.0f, 1.0f, tokenIds)
        assertContentEquals(
            intArrayOf(
                tokenIds['a' - 'a'],
                tokenIds['q' - 'a'],
                tokenIds['w' - 'a'],
                tokenIds['s' - 'a'],
            ),
            tap.letterIds,
        )
        assertEquals(tap.weights[1], tap.weights[2], 1e-7f)
    }

    @Test fun invalidInputsAreRejected() {
        assertFailsWith<IllegalArgumentException> {
            QwertyTapBlend.blend(1f, 1f, IntArray(25))
        }
        assertFailsWith<IllegalArgumentException> {
            QwertyTapBlend.blend(1f, 1f, tokenIds, temperature = 0f)
        }
        assertFailsWith<IllegalArgumentException> {
            QwertyTapBlend.blend(Float.NaN, 1f, tokenIds)
        }
        assertFailsWith<IllegalArgumentException> { QwertyTapBlend.centerX('A') }
    }
}
