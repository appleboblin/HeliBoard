// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.model

import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * End-to-end checks against the exported model files, which stay outside the
 * repository.  Set -PenglishModel.dir=<dir> or ENGLISH_MODEL_DIR to the gguf
 * directory (model-q6_k.gguf, model-f16.gguf, letter-embeddings.f32/.json).
 */
class EnglishModelEndToEndTest {
    @Test
    fun q6kNextWordsTokenizerAndPrefixReuse() {
        val directory = assumeModelDir()
        val modelFile = File(directory, "model-q6_k.gguf")
        assertTrue(modelFile.isFile, "model-q6_k.gguf is missing from ${directory.absolutePath}")

        EnglishModel(modelFile.absolutePath, threads = 1).use { model ->
            assertEquals(512, model.nEmbd)
            assertEquals(16000, model.nVocab)

            // llama_tokenize matches SentencePiece on spaces, punctuation,
            // accents, newlines and an email address.
            assertContentEquals(intArrayOf(), model.tokenize(""))
            assertContentEquals(intArrayOf(5346), model.tokenize("hello"))
            assertContentEquals(intArrayOf(13290, 5346), model.tokenize(" hello"))
            assertContentEquals(intArrayOf(6099, 13312, 975, 13365), model.tokenize("Hello, world!"))
            assertContentEquals(intArrayOf(263, 13290, 281), model.tokenize("a  b"))
            assertContentEquals(intArrayOf(1612, 13320, 16, 1326, 13327), model.tokenize("line1\nline2"))
            assertContentEquals(intArrayOf(1090, 13306, 13391), model.tokenize("café"))
            assertContentEquals(
                intArrayOf(2272, 13393, 1216, 351, 753, 13311, 1668),
                model.tokenize("user@example.com"),
            )

            val contextIds = model.tokenize("I'm going to the")
            assertContentEquals(intArrayOf(314, 13324, 13304, 1292, 290, 267), contextIds)
            val prompt = model.prompt(contextIds)
            assertContentEquals(intArrayOf(1, 314, 13324, 13304, 1292, 290, 267, 3, 4), prompt.inputIds)

            val cold = model.suggest("I'm going to the")
            val coldFed = model.fedPositions
            assertEquals(listOf("end", "next", "right"), cold.map { it.word })
            assertTrue(coldFed > 0, "the cold search fed no positions")

            val warm = model.suggest("I'm going to the")
            val warmFed = model.fedPositions - coldFed
            assertEquals(cold.map { it.word }, warm.map { it.word }, "prefix reuse changed the words")
            cold.zip(warm).forEach { (first, second) ->
                assertEquals(
                    first.score,
                    second.score,
                    1e-4,
                    "prefix reuse changed the score of '${first.word}'",
                )
            }
            assertTrue(
                warmFed < coldFed,
                "prefix reuse did not save work: cold fed $coldFed positions, warm fed $warmFed",
            )
            assertTrue(
                warmFed * 2 < coldFed,
                "prefix reuse saved too little: cold fed $coldFed positions, warm fed $warmFed",
            )

            val weather = model.suggest("The weather is really")
            assertEquals(listOf("good", "interesting", "hard"), weather.map { it.word })

            // A longer context keeps its last 32 token ids in suggest().
            val longContext = (1..6).joinToString(" ") {
                "The quick brown fox jumps over the lazy dog while the weather is really"
            }
            assertTrue(model.tokenize(longContext).size > 32)
            val longWords = model.suggest(longContext)
            assertEquals(
                model.words(
                    model.prompt(model.tokenize(longContext).takeLast(32).toIntArray())
                ).map { it.word },
                longWords.map { it.word },
            )
        }
    }

    @Test
    fun f16ModelGivesSensibleWords() {
        val directory = assumeModelDir()
        val modelFile = File(directory, "model-f16.gguf")
        assertTrue(modelFile.isFile, "model-f16.gguf is missing from ${directory.absolutePath}")

        EnglishModel(modelFile.absolutePath, threads = 1).use { model ->
            assertEquals(listOf("end", "next", "way"), model.suggest("I'm going to the").map { it.word })
            assertEquals(
                listOf("good", "interesting", "a"),
                model.suggest("The weather is really").map { it.word },
            )
        }
    }

    @Test
    fun closedModelRejectsCalls() {
        val directory = assumeModelDir()
        val modelFile = File(directory, "model-q6_k.gguf")
        assertTrue(modelFile.isFile, "model-q6_k.gguf is missing from ${directory.absolutePath}")
        val model = EnglishModel(modelFile.absolutePath, threads = 1)
        model.close()
        model.close()
        assertFailsWith<IllegalStateException> { model.tokenize("hello") }
        assertFailsWith<IllegalStateException> { model.prompt(intArrayOf()) }
        assertFailsWith<IllegalStateException> { model.fedPositions }
    }

    @Test
    fun tapsUseLetterRowsAndWrongLetterTableChangesAnswers() {
        val directory = assumeModelDir()
        val modelFile = File(directory, "model-q6_k.gguf")
        assertTrue(modelFile.isFile, "model-q6_k.gguf is missing from ${directory.absolutePath}")
        val tokenIds = readLetterTokenIds(directory)
        fun tap(letter: Char) = Tap(
            intArrayOf(tokenIds[letter - 'a']),
            floatArrayOf(1.0f),
        )

        val contextIds = intArrayOf(314, 803, 267) // "I think the" without BOS
        val taps = listOf(tap('h'), tap('e'), tap('l'))
        val expected = listOf("help", "helpers", "he'll")

        EnglishModel(modelFile.absolutePath, directory.absolutePath, threads = 1).use { model ->
            assertContentEquals(contextIds, model.tokenize("I think the"))
            val prompt = model.prompt(contextIds, taps)
            assertContentEquals(
                intArrayOf(1, 314, 803, 267, 3, 0, 0, 0, 4),
                prompt.inputIds,
            )
            assertEquals(expected, model.words(prompt).map { it.word })
        }

        val moved = Files.createTempDirectory("heliboard-moved-letters").toFile()
        try {
            writeMovedLetterTable(directory, moved)
            EnglishModel(modelFile.absolutePath, moved.absolutePath, threads = 1).use { model ->
                val movedWords = model.words(model.prompt(contextIds, taps)).map { it.word }
                assertNotEquals(
                    expected,
                    movedWords,
                    "moving the letter rows by one letter did not change the tap answers",
                )
            }

            // A letter file whose bytes no longer match its JSON checksum is refused.
            val rows = File(moved, "letter-embeddings.f32")
            val corrupted = rows.readBytes()
            corrupted[0] = (corrupted[0].toInt() xor 1).toByte()
            rows.writeBytes(corrupted)
            assertFailsWith<IllegalArgumentException> {
                EnglishModel(modelFile.absolutePath, moved.absolutePath, threads = 1)
            }
        } finally {
            deleteRecursively(moved)
        }
    }
}
