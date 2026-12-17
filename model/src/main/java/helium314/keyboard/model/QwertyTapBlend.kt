// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.model

/**
 * The model's idealised QWERTY layout and the 4-nearest-letter tap blend.
 *
 * The values come from `configs/layouts/qwerty.toml` and `configs/taps.toml` in
 * appleboblin/keyboard-model: key centres in key-width units, with the second
 * letter row offset by half a key. A tap becomes its four nearest letters,
 * weighted by a softmax over minus the squared distance with temperature 1.
 */
object QwertyTapBlend {
    const val BLEND_K = 4
    const val BLEND_TEMPERATURE = 1.0f

    // Letter centres in a-to-z order, matching qwerty.toml.
    private val CENTER_X = floatArrayOf(
        1.0f, 6.0f, 4.0f, 3.0f, 2.5f, 4.0f, 5.0f, 6.0f, 7.5f, 7.0f, 8.0f, 9.0f, 8.0f,
        7.0f, 8.5f, 9.5f, 0.5f, 3.5f, 2.0f, 4.5f, 6.5f, 5.0f, 1.5f, 3.0f, 5.5f, 2.0f,
    )
    private val CENTER_Y = floatArrayOf(
        1.5f, 2.5f, 2.5f, 1.5f, 0.5f, 1.5f, 1.5f, 1.5f, 0.5f, 1.5f, 1.5f, 1.5f, 2.5f,
        2.5f, 0.5f, 0.5f, 0.5f, 0.5f, 1.5f, 0.5f, 0.5f, 2.5f, 0.5f, 2.5f, 0.5f, 2.5f,
    )

    /** The x centre of lower-case [letter] in the model's layout. */
    fun centerX(letter: Char): Float = CENTER_X[letterIndex(letter)]

    /** The y centre of lower-case [letter] in the model's layout. */
    fun centerY(letter: Char): Float = CENTER_Y[letterIndex(letter)]

    private fun letterIndex(letter: Char): Int {
        require(letter in 'a'..'z') { "not a lowercase ASCII letter: $letter" }
        return letter - 'a'
    }

    /**
     * Blends a tap at ([x], [y]) in model units into its nearest [k] letters,
     * returning the token ids from [letterTokenIds] (one per letter a-z) and
     * the softmax weights, nearest first.
     */
    @JvmOverloads
    fun blend(
        x: Float,
        y: Float,
        letterTokenIds: IntArray,
        k: Int = BLEND_K,
        temperature: Float = BLEND_TEMPERATURE,
    ): Tap {
        require(letterTokenIds.size == 26) {
            "expected 26 letter token ids, got ${letterTokenIds.size}"
        }
        require(k in 1..26) { "blend k must be between 1 and 26" }
        require(temperature > 0.0f && temperature.isFinite()) {
            "blend temperature must be positive"
        }
        require(x.isFinite() && y.isFinite()) { "tap coordinates must be finite" }

        val distances = FloatArray(26)
        for (index in 0 until 26) {
            val dx = x - CENTER_X[index]
            val dy = y - CENTER_Y[index]
            distances[index] = dx * dx + dy * dy
        }
        val nearest = IntArray(k)
        val used = BooleanArray(26)
        for (slot in 0 until k) {
            var best = -1
            var bestDistance = Float.POSITIVE_INFINITY
            for (index in 0 until 26) {
                if (used[index]) continue
                val distance = distances[index]
                if (distance < bestDistance ||
                    (distance == bestDistance && (best < 0 || index < best))
                ) {
                    best = index
                    bestDistance = distance
                }
            }
            used[best] = true
            nearest[slot] = best
        }

        val nearestDistance = distances[nearest[0]]
        val weights = FloatArray(k)
        var total = 0.0f
        for (slot in 0 until k) {
            val weight = Math.exp(
                -((distances[nearest[slot]] - nearestDistance) / temperature).toDouble()
            ).toFloat()
            weights[slot] = weight
            total += weight
        }
        for (slot in 0 until k) {
            weights[slot] /= total
        }
        return Tap(
            letterIds = IntArray(k) { letterTokenIds[nearest[it]] },
            weights = weights,
        )
    }
}
