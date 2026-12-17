// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.model

import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Checks the native tokenizer, prompt builder and word search against the
 * reference cases from appleboblin/keyboard-model#40.  The JSON file is not
 * committed: pass -PenglishModel.referenceCases=<path> or set
 * ENGLISH_MODEL_REFERENCE_CASES.  The model files come from
 * -PenglishModel.dir=<dir> or ENGLISH_MODEL_DIR.  Without the reference file
 * the tests skip with a message saying how to provide it.
 */
class EnglishModelReferenceCasesTest {
    @Test
    fun referenceCasesMatch() {
        val goldenFile = assumeReferenceCases()
        val modelDir = assumeModelDir()
        val golden = parseGoldenFile(goldenFile.readText())
        assertEquals(1, golden.schema)
        assertEquals(4, golden.beam)
        assertEquals(12, golden.maxWordTokens)
        assertEquals(32, golden.maxContextTokens)
        assertEquals(24, golden.maxTaps)
        assertTrue(golden.cases.isNotEmpty(), "reference file has no cases")

        val gguf = File(modelDir, golden.gguf)
        assertTrue(gguf.isFile, "golden GGUF ${golden.gguf} is missing from ${modelDir.absolutePath}")
        assertEquals(
            golden.ggufSha256,
            sha256(gguf),
            "the GGUF file does not match the sha256 recorded in $goldenFile",
        )
        val letters = File(modelDir, golden.letters)
        assertTrue(
            letters.isFile,
            "golden letter file ${golden.letters} is missing from ${modelDir.absolutePath}",
        )
        assertEquals(
            golden.lettersSha256,
            sha256(letters),
            "the letter file does not match the sha256 recorded in $goldenFile",
        )

        EnglishModel(gguf.absolutePath, modelDir.absolutePath, threads = 1).use { model ->
            var wordSetDifferences = 0
            for (case in golden.cases) {
                val tokens = model.tokenize(case.contextText)
                val expectedContext = if (golden.maxContextTokens > 0) {
                    tokens.takeLast(golden.maxContextTokens)
                } else {
                    emptyList()
                }
                assertEquals(
                    case.contextIds.toList(),
                    expectedContext,
                    "tokens differ for ${case.label}",
                )
                val prompt = model.prompt(case.contextIds, case.taps.map { it.toTap() })
                assertContentEquals(
                    case.promptIds,
                    prompt.inputIds,
                    "prompt differs for ${case.label}",
                )
                val actual = model.words(
                    prompt,
                    top = 3,
                    beam = golden.beam,
                    maxWordTokens = golden.maxWordTokens,
                )
                assertNull(
                    referenceMismatch(case, actual),
                    "reference mismatch for ${case.label}",
                )
                if (hasDifferentTop3WordSet(case, actual)) {
                    wordSetDifferences += 1
                }
            }
            assertTrue(
                wordSetDifferences <= REFERENCE_WORD_SET_DIFFERENCES_LIMIT,
                "$wordSetDifferences reference cases have a different top-3 word set; " +
                    "the limit is $REFERENCE_WORD_SET_DIFFERENCES_LIMIT",
            )
        }
    }

    @Test
    fun tapCoordinatesBlendAndSearchMatchReferenceCases() {
        val goldenFile = assumeReferenceCases()
        val modelDir = assumeModelDir()
        val golden = parseGoldenFile(goldenFile.readText())
        val gguf = File(modelDir, golden.gguf)
        assertTrue(gguf.isFile, "golden GGUF ${golden.gguf} is missing from ${modelDir.absolutePath}")
        assertEquals(golden.ggufSha256, sha256(gguf))

        EnglishModel(gguf.absolutePath, modelDir.absolutePath, threads = 1).use { model ->
            var tapCases = 0
            var tapsChecked = 0
            var wordSetDifferences = 0
            for (case in golden.cases) {
                if (case.taps.isEmpty()) continue
                tapCases += 1
                val blended = case.taps.map { goldenTap ->
                    val tap = model.tap(goldenTap.x.toFloat(), goldenTap.y.toFloat())
                    assertContentEquals(
                        goldenTap.letterIds,
                        tap.letterIds,
                        "blended letter ids differ for ${case.label} at (${goldenTap.x}, ${goldenTap.y})",
                    )
                    for (index in goldenTap.weights.indices) {
                        assertEquals(
                            goldenTap.weights[index],
                            tap.weights[index],
                            1e-5f,
                            "blended weight $index differs for ${case.label} at (${goldenTap.x}, ${goldenTap.y})",
                        )
                    }
                    tapsChecked += 1
                    tap
                }
                val prompt = model.prompt(case.contextIds, blended)
                assertContentEquals(
                    case.promptIds,
                    prompt.inputIds,
                    "prompt differs for ${case.label}",
                )
                val actual = model.words(
                    prompt,
                    top = 3,
                    beam = golden.beam,
                    maxWordTokens = golden.maxWordTokens,
                )
                assertNull(
                    referenceMismatch(case, actual),
                    "reference mismatch for ${case.label}",
                )
                if (hasDifferentTop3WordSet(case, actual)) {
                    wordSetDifferences += 1
                }
            }
            assertTrue(tapCases > 0, "reference file has no tap cases")
            assertTrue(
                wordSetDifferences <= REFERENCE_WORD_SET_DIFFERENCES_LIMIT,
                "$wordSetDifferences of $tapCases tap cases have a different top-3 word set " +
                    "($tapsChecked taps checked); the limit is $REFERENCE_WORD_SET_DIFFERENCES_LIMIT",
            )
        }
    }

    @Test
    fun movedLetterTableFailsReferenceCases() {
        val goldenFile = assumeReferenceCases()
        val modelDir = assumeModelDir()
        val golden = parseGoldenFile(goldenFile.readText())
        val gguf = File(modelDir, golden.gguf)
        assertTrue(gguf.isFile, "golden GGUF ${golden.gguf} is missing from ${modelDir.absolutePath}")
        assertEquals(golden.ggufSha256, sha256(gguf))

        val moved = Files.createTempDirectory("heliboard-moved-reference-letters").toFile()
        try {
            writeMovedLetterTable(modelDir, moved)
            EnglishModel(gguf.absolutePath, moved.absolutePath, threads = 1).use { model ->
                var mismatches = 0
                var wordSetDifferences = 0
                for (case in golden.cases) {
                    val prompt = model.prompt(case.contextIds, case.taps.map { it.toTap() })
                    val actual = model.words(
                        prompt,
                        top = 3,
                        beam = golden.beam,
                        maxWordTokens = golden.maxWordTokens,
                    )
                    if (referenceMismatch(case, actual) != null) {
                        mismatches += 1
                    }
                    if (hasDifferentTop3WordSet(case, actual)) {
                        wordSetDifferences += 1
                    }
                }
                assertTrue(
                    mismatches > 0 ||
                        wordSetDifferences > REFERENCE_WORD_SET_DIFFERENCES_LIMIT,
                    "moving the letter rows by one letter left all ${golden.cases.size} " +
                        "reference cases passing ($mismatches mismatches, " +
                        "$wordSetDifferences word-set differences); the tap table is not checked",
                )
            }
        } finally {
            deleteRecursively(moved)
        }
    }

    @Test
    fun framingMutationWithoutTypedEndFailsReferenceCases() {
        val goldenFile = assumeReferenceCases()
        val modelDir = assumeModelDir()
        val golden = parseGoldenFile(goldenFile.readText())
        val gguf = File(modelDir, golden.gguf)
        assertTrue(gguf.isFile, "golden GGUF ${golden.gguf} is missing from ${modelDir.absolutePath}")
        assertEquals(golden.ggufSha256, sha256(gguf))

        EnglishModel(gguf.absolutePath, modelDir.absolutePath, threads = 1).use { model ->
            var mismatches = 0
            var wordSetDifferences = 0
            for (case in golden.cases) {
                val prompt = model.prompt(case.contextIds, case.taps.map { it.toTap() })
                val withoutTypedEnd = prompt.inputIds.copyOf(prompt.inputIds.size - 1)
                val mutated = Prompt(withoutTypedEnd, prompt.tapPositions, prompt.taps)
                val actual = model.words(
                    mutated,
                    top = 3,
                    beam = golden.beam,
                    maxWordTokens = golden.maxWordTokens,
                )
                if (referenceMismatch(case, actual) != null) {
                    mismatches += 1
                }
                if (hasDifferentTop3WordSet(case, actual)) {
                    wordSetDifferences += 1
                }
            }
            assertTrue(
                mismatches > 0 ||
                    wordSetDifferences > REFERENCE_WORD_SET_DIFFERENCES_LIMIT,
                "dropping <typed_end> left all ${golden.cases.size} reference cases passing " +
                    "($mismatches mismatches, $wordSetDifferences word-set differences); " +
                    "the framing is not checked",
            )
        }
    }

    @Test
    fun blendK3MutationFailsReferenceCases() {
        val goldenFile = assumeReferenceCases()
        val modelDir = assumeModelDir()
        val golden = parseGoldenFile(goldenFile.readText())
        val gguf = File(modelDir, golden.gguf)
        assertTrue(gguf.isFile, "golden GGUF ${golden.gguf} is missing from ${modelDir.absolutePath}")
        assertEquals(golden.ggufSha256, sha256(gguf))

        EnglishModel(gguf.absolutePath, modelDir.absolutePath, threads = 1).use { model ->
            var mismatches = 0
            var wordSetDifferences = 0
            for (case in golden.cases) {
                val prompt = model.prompt(case.contextIds, case.taps.map { it.toK3Tap() })
                val actual = model.words(
                    prompt,
                    top = 3,
                    beam = golden.beam,
                    maxWordTokens = golden.maxWordTokens,
                )
                if (referenceMismatch(case, actual) != null) {
                    mismatches += 1
                }
                if (hasDifferentTop3WordSet(case, actual)) {
                    wordSetDifferences += 1
                }
            }
            assertTrue(
                mismatches > 0 ||
                    wordSetDifferences > REFERENCE_WORD_SET_DIFFERENCES_LIMIT,
                "blending taps with k=3 left all ${golden.cases.size} reference cases passing " +
                    "($mismatches mismatches, $wordSetDifferences word-set differences)",
            )
        }
    }
}
