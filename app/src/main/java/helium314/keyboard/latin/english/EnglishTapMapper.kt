// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.english

import helium314.keyboard.keyboard.Key
import helium314.keyboard.keyboard.KeyDetector
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.latin.common.InputPointers
import helium314.keyboard.model.QwertyTapBlend

/** A tap in the model's key-width units, ready to blend into letter tokens. */
data class ModelTapPoint(val x: Float, val y: Float)

/**
 * Maps HeliBoard's pointer coordinates for the word being typed into the
 * model's qwerty layout.
 *
 * Each pointer is matched to its key with HeliBoard's [KeyDetector]. The
 * pointer's offset from that key's centre, divided by the key's width and
 * height, is added to the same letter's centre in [QwertyTapBlend]. So a tap
 * 0.3 keys right of f lands 0.3 keys right of f in the model's layout, whatever
 * the keyboard size or extra keys. A pointer on a non-letter key (or outside
 * the keys) ends the word, and only the first [MAX_TAPS] taps are kept.
 */
object EnglishTapMapper {
    const val MAX_TAPS = 24

    @JvmStatic
    fun map(pointers: InputPointers, keyboard: Keyboard?): List<ModelTapPoint> {
        if (keyboard == null) return emptyList()
        val detector = KeyDetector()
        detector.setKeyboard(keyboard, 0f, 0f)
        val xs = pointers.xCoordinates
        val ys = pointers.yCoordinates
        val count = minOf(pointers.pointerSize, MAX_TAPS)
        val result = ArrayList<ModelTapPoint>(count)
        for (index in 0 until count) {
            val key = detector.detectHitKey(xs[index], ys[index]) ?: break
            val letter = letterOf(key) ?: break
            val width = key.width
            val height = key.height
            if (width <= 0 || height <= 0) break
            val offsetX = (xs[index] - (key.x + width / 2f)) / width
            val offsetY = (ys[index] - (key.y + height / 2f)) / height
            result.add(
                ModelTapPoint(
                    x = QwertyTapBlend.centerX(letter) + offsetX,
                    y = QwertyTapBlend.centerY(letter) + offsetY,
                )
            )
        }
        return result
    }

    private fun letterOf(key: Key): Char? {
        val code = key.code
        return when (code) {
            in 'a'.code..'z'.code -> code.toChar()
            in 'A'.code..'Z'.code -> (code + ('a'.code - 'A'.code)).toChar()
            else -> null
        }
    }
}
