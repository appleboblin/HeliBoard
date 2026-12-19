// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.model

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * The reference cases from appleboblin/keyboard-model#40 on an Android device
 * or emulator, through the real JNI library and [EnglishModel].
 *
 * The files stay off the device image. Push them and pass their paths as
 * instrumentation arguments:
 *
 *   adb shell am instrument -w \
 *     -e referenceCases /data/local/tmp/english-model/golden.json \
 *     -e modelDir /data/local/tmp/english-model/gguf \
 *     helium314.keyboard.model.test/androidx.test.runner.AndroidJUnitRunner
 *
 * Without those arguments (or a missing file) the test skips and says why.
 */
class EnglishModelReferenceInstrumentedTest {
    @Test
    fun referenceCasesMatch() {
        val arguments = InstrumentationRegistry.getArguments()
        val goldenPath = arguments.getString("referenceCases")
        assumeTrue(
            "reference cases file not set; pass -e referenceCases <golden.json> " +
                "to the instrumentation command",
            !goldenPath.isNullOrBlank(),
        )
        val goldenFile = File(goldenPath!!)
        assumeTrue(
            "reference cases file not found at ${goldenFile.absolutePath}; push it " +
                "and pass -e referenceCases <golden.json>",
            goldenFile.isFile,
        )
        val modelDirPath = arguments.getString("modelDir")
        assumeTrue(
            "model directory not set; push model-q6_k.gguf and letter-embeddings.* " +
                "and pass -e modelDir <dir>",
            !modelDirPath.isNullOrBlank(),
        )
        val modelDir = File(modelDirPath!!)
        assumeTrue(
            "model directory not found at ${modelDir.absolutePath}",
            modelDir.isDirectory,
        )

        val golden = parseGolden(goldenFile.readText())
        assertEquals(1, golden.schema)
        assertEquals(4, golden.beam)
        assertEquals(12, golden.maxWordTokens)
        assertEquals(32, golden.maxContextTokens)
        assertEquals(24, golden.maxTaps)
        assertTrue("reference file has no cases", golden.cases.isNotEmpty())

        val gguf = File(modelDir, golden.gguf)
        val letters = File(modelDir, golden.letters)
        assumeTrue(
            "missing ${listOf(gguf, letters, File(modelDir, "letter-embeddings.json")).filterNot { it.isFile }} " +
                "in ${modelDir.absolutePath}",
            gguf.isFile && letters.isFile && File(modelDir, "letter-embeddings.json").isFile,
        )
        assertEquals(
            "the GGUF file does not match the sha256 recorded in $goldenFile",
            golden.ggufSha256,
            sha256(gguf),
        )
        assertEquals(
            "the letter file does not match the sha256 recorded in $goldenFile",
            golden.lettersSha256,
            sha256(letters),
        )

        EnglishModel(gguf.absolutePath, modelDir.absolutePath, threads = 1).use { model ->
            for (case in golden.cases) {
                val tokens = model.tokenize(case.contextText)
                val expectedContext = if (golden.maxContextTokens > 0) {
                    tokens.takeLast(golden.maxContextTokens)
                } else {
                    emptyList()
                }
                assertEquals(
                    "tokens differ for ${case.label}",
                    case.contextIds.toList(),
                    expectedContext,
                )
                val prompt = model.prompt(case.contextIds, case.taps.map { it.toTap() })
                assertArrayEquals(
                    "prompt differs for ${case.label}",
                    case.promptIds,
                    prompt.inputIds,
                )
                val actual = model.words(
                    prompt,
                    top = 3,
                    beam = golden.beam,
                    maxWordTokens = golden.maxWordTokens,
                )
                assertEquals(
                    "different number of words for ${case.label}: $actual",
                    case.top3.size,
                    actual.size,
                )
                // The first two reference words may swap when they score less
                // than TOP_TIE_GAP apart (same rule as the host reference test).
                val topTie = case.top3.size >= 2 && actual.size >= 2 &&
                    actual[0].word == case.top3[1].word &&
                    actual[1].word == case.top3[0].word &&
                    case.top3[0].logScore - case.top3[1].logScore < TOP_TIE_GAP &&
                    kotlin.math.abs(actual[0].score - actual[1].score) < TOP_TIE_GAP
                if (!topTie) {
                    assertEquals(
                        "top word differs for ${case.label}: $actual",
                        case.top3[0].word,
                        actual[0].word,
                    )
                }
                for (index in case.top3.indices) {
                    val expected = case.top3[index]
                    val got = actual[index]
                    val difference = kotlin.math.abs(got.score - expected.logScore)
                    assertTrue(
                        "score of rank ${index + 1} '${got.word}' differs by $difference " +
                            "from '${expected.word}' for ${case.label}: $actual",
                        difference <= SCORE_TOLERANCE,
                    )
                    if (index > 0) {
                        val previousGap = case.top3[index - 1].logScore - expected.logScore
                        val nextGap = if (index + 1 < case.top3.size) {
                            expected.logScore - case.top3[index + 1].logScore
                        } else {
                            Double.POSITIVE_INFINITY
                        }
                        if (kotlin.math.min(previousGap, nextGap) > SCORE_TOLERANCE) {
                            assertEquals(
                                "word at rank ${index + 1} differs for ${case.label}: $actual",
                                expected.word,
                                got.word,
                            )
                        }
                    }
                }
            }
        }
    }

    private companion object {
        // Same measured tolerance as the host reference test (max 1.991,
        // chosen as 3.5 over the 3.104 gap at case 22's flipped third word).
        const val SCORE_TOLERANCE = 3.5

        // Same as the host reference test's REFERENCE_TOP_TIE_GAP.
        const val TOP_TIE_GAP = 0.02
    }

    private data class GoldenTap(
        val letterIds: IntArray,
        val weights: FloatArray,
    ) {
        fun toTap() = Tap(letterIds.copyOf(), weights.copyOf())
    }

    private data class GoldenTopWord(val word: String, val logScore: Double)

    private data class GoldenCase(
        val index: Int,
        val kind: String,
        val target: String,
        val contextText: String,
        val contextIds: IntArray,
        val taps: List<GoldenTap>,
        val promptIds: IntArray,
        val top3: List<GoldenTopWord>,
    ) {
        val label: String get() = "case $index ($kind, target=$target)"
    }

    private data class GoldenFile(
        val schema: Int,
        val beam: Int,
        val maxWordTokens: Int,
        val maxContextTokens: Int,
        val maxTaps: Int,
        val gguf: String,
        val ggufSha256: String,
        val letters: String,
        val lettersSha256: String,
        val cases: List<GoldenCase>,
    )

    private fun JsonObject.string(key: String): String =
        getValue(key).jsonPrimitive.content

    private fun JsonObject.int(key: String): Int =
        getValue(key).jsonPrimitive.int

    private fun JsonObject.double(key: String): Double =
        getValue(key).jsonPrimitive.double

    private fun JsonObject.array(key: String): JsonArray =
        getValue(key).jsonArray

    private fun parseGolden(text: String): GoldenFile {
        val root = Json.parseToJsonElement(text).jsonObject
        val cases = root.array("cases").mapIndexed { index, element ->
            val case = element.jsonObject
            val taps = case.array("taps").map { tapElement ->
                val tap = tapElement.jsonObject
                GoldenTap(
                    letterIds = tap.array("letter_ids").map { it.jsonPrimitive.int }.toIntArray(),
                    weights = tap.array("weights").map { it.jsonPrimitive.double.toFloat() }.toFloatArray(),
                )
            }
            val top3 = case.array("top3").map { topElement ->
                val top = topElement.jsonObject
                GoldenTopWord(top.string("word"), top.double("log_score"))
            }
            GoldenCase(
                index = index,
                kind = case.string("kind"),
                target = case.string("target"),
                contextText = case.string("context_text"),
                contextIds = case.array("context_ids").map { it.jsonPrimitive.int }.toIntArray(),
                taps = taps,
                promptIds = case.array("prompt_ids").map { it.jsonPrimitive.int }.toIntArray(),
                top3 = top3,
            )
        }
        return GoldenFile(
            schema = root.int("schema"),
            beam = root.int("beam"),
            maxWordTokens = root.int("max_word_tokens"),
            maxContextTokens = root.int("max_context_tokens"),
            maxTaps = root.int("max_taps"),
            gguf = root.string("gguf"),
            ggufSha256 = root.string("gguf_sha256"),
            letters = root.string("letters"),
            lettersSha256 = root.string("letters_sha256"),
            cases = cases,
        )
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
