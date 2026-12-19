package helium314.keyboard.model

import org.junit.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ReferenceTopTieTest {
    private fun case(vararg words: Pair<String, Double>) = GoldenCase(
        index = 0,
        kind = "test",
        target = "x",
        contextText = "",
        contextIds = intArrayOf(),
        taps = emptyList(),
        promptIds = intArrayOf(),
        top3 = words.map { (word, score) -> GoldenTopWord(word, score) },
    )

    private fun actual(vararg words: Pair<String, Double>) =
        words.map { (word, score) -> WordScore(word, score) }

    @Test fun swappedTopTwoWithinTheTieGapMatch() {
        // Case 61 of the fitted-10h reference against the host build.
        val reference = case("The" to -1.6708, "In" to -1.6791, "It" to -3.7264)
        assertNull(referenceMismatch(reference, actual("In" to -1.6619, "The" to -1.6780, "It" to -3.7697)))
    }

    @Test fun swappedTopTwoBeyondTheTieGapFail() {
        val reference = case("The" to -1.60, "In" to -1.70, "It" to -3.70)
        assertNotNull(referenceMismatch(reference, actual("In" to -1.65, "The" to -1.66, "It" to -3.70)))
    }

    @Test fun swappedTopTwoInTheWrongOrderBelowFail() {
        // The top two swap, but the reference top word drops to third.
        val reference = case("The" to -1.6708, "In" to -1.6791, "It" to -3.7264)
        assertNotNull(referenceMismatch(reference, actual("In" to -1.6619, "It" to -3.7697, "The" to -1.6780)))
    }

    @Test fun swappedTopTwoFailWhenTheHostBuildScoresThemFarApart() {
        val reference = case("The" to -1.6708, "In" to -1.6791, "It" to -3.7264)
        assertNotNull(referenceMismatch(reference, actual("In" to -1.30, "The" to -1.90, "It" to -3.7697)))
    }

    @Test fun aThirdWordOnTopFailsEvenWhenTheTopTwoTie() {
        val reference = case("The" to -1.670, "In" to -1.679, "It" to -1.69)
        assertNotNull(referenceMismatch(reference, actual("It" to -1.66, "The" to -1.67, "In" to -1.68)))
    }
}
