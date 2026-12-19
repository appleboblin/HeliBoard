// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue
import java.io.File
import java.security.MessageDigest

internal const val REFERENCE_CASES_PROPERTY = "englishModel.referenceCases"
internal const val REFERENCE_CASES_ENV = "ENGLISH_MODEL_REFERENCE_CASES"
internal const val MODEL_DIR_PROPERTY = "englishModel.dir"
internal const val MODEL_DIR_ENV = "ENGLISH_MODEL_DIR"

internal fun configuredPath(property: String, environment: String): File? {
    val value = System.getProperty(property)?.takeIf { it.isNotBlank() }
        ?: System.getenv(environment)?.takeIf { it.isNotBlank() }
        ?: return null
    return File(value)
}

internal fun assumeReferenceCases(): File {
    val file = configuredPath(REFERENCE_CASES_PROPERTY, REFERENCE_CASES_ENV)
    assumeTrue(
        "reference cases file not set; pass -P$REFERENCE_CASES_PROPERTY=" +
            "<path> or set $REFERENCE_CASES_ENV",
        file != null,
    )
    assumeTrue(
        "reference cases file not found at ${file!!.absolutePath}; " +
            "pass -P$REFERENCE_CASES_PROPERTY=<path> or set $REFERENCE_CASES_ENV",
        file.isFile,
    )
    return file
}

internal fun assumeModelDir(): File {
    val directory = configuredPath(MODEL_DIR_PROPERTY, MODEL_DIR_ENV)
    assumeTrue(
        "model directory not set; pass -P$MODEL_DIR_PROPERTY=<dir> or set $MODEL_DIR_ENV",
        directory != null,
    )
    val dir = directory!!
    assumeTrue(
        "model directory not found at ${dir.absolutePath}; pass " +
            "-P$MODEL_DIR_PROPERTY=<dir> or set $MODEL_DIR_ENV",
        dir.isDirectory,
    )
    val required = listOf(
        "model-q6_k.gguf",
        "letter-embeddings.f32",
        "letter-embeddings.json",
    )
    val missing = required.filterNot { File(dir, it).isFile }
    assumeTrue(
        "model directory ${dir.absolutePath} is missing $missing; pass " +
            "-P$MODEL_DIR_PROPERTY=<dir> or set $MODEL_DIR_ENV",
        missing.isEmpty(),
    )
    return dir
}

internal fun sha256(file: File): String {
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

internal fun sha256(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(bytes)
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal fun JsonObject.requireString(key: String): String =
    getValue(key).jsonPrimitive.also {
        require(it.isString) { "golden field $key is not a string" }
    }.content

internal fun JsonObject.requireInt(key: String): Int = getValue(key).jsonPrimitive.int

internal fun JsonObject.requireDouble(key: String): Double =
    getValue(key).jsonPrimitive.double

internal fun JsonObject.requireArray(key: String): JsonArray = getValue(key).jsonArray

internal data class GoldenTap(
    val x: Double,
    val y: Double,
    val letterIds: IntArray,
    val weights: FloatArray,
) {
    fun toTap() = Tap(letterIds.copyOf(), weights.copyOf())

    /**
     * The tap as blend k=3 would produce it instead of k=4: keep the three
     * nearest letters and renormalise their weights.
     */
    fun toK3Tap(): Tap {
        val kept = minOf(3, letterIds.size)
        val sum = (0 until kept).sumOf { weights[it].toDouble() }
        require(sum > 0.0) { "tap has no positive weights to renormalise" }
        return Tap(
            letterIds.copyOf(kept),
            FloatArray(kept) { (weights[it] / sum).toFloat() },
        )
    }
}

internal data class GoldenTopWord(val word: String, val logScore: Double)

internal data class GoldenCase(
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

internal data class GoldenFile(
    val schema: Int,
    val seed: Int,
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

internal fun parseGoldenFile(text: String): GoldenFile {
    val root = Json.parseToJsonElement(text).jsonObject
    val cases = root.requireArray("cases").mapIndexed { index, element ->
        val case = element.jsonObject
        val taps = case.requireArray("taps").map { tapElement ->
            val tap = tapElement.jsonObject
            GoldenTap(
                x = tap.requireDouble("x"),
                y = tap.requireDouble("y"),
                letterIds = tap.requireArray("letter_ids").map { it.jsonPrimitive.int }.toIntArray(),
                weights = tap.requireArray("weights").map { it.jsonPrimitive.double.toFloat() }.toFloatArray(),
            )
        }
        val top3 = case.requireArray("top3").map { topElement ->
            val top = topElement.jsonObject
            GoldenTopWord(top.requireString("word"), top.requireDouble("log_score"))
        }
        GoldenCase(
            index = index,
            kind = case.requireString("kind"),
            target = case.requireString("target"),
            contextText = case.requireString("context_text"),
            contextIds = case.requireArray("context_ids").map { it.jsonPrimitive.int }.toIntArray(),
            taps = taps,
            promptIds = case.requireArray("prompt_ids").map { it.jsonPrimitive.int }.toIntArray(),
            top3 = top3,
        )
    }
    return GoldenFile(
        schema = root.requireInt("schema"),
        seed = root.requireInt("seed"),
        beam = root.requireInt("beam"),
        maxWordTokens = root.requireInt("max_word_tokens"),
        maxContextTokens = root.requireInt("max_context_tokens"),
        maxTaps = root.requireInt("max_taps"),
        gguf = root.requireString("gguf"),
        ggufSha256 = root.requireString("gguf_sha256"),
        letters = root.requireString("letters"),
        lettersSha256 = root.requireString("letters_sha256"),
        cases = cases,
    )
}

internal fun readLetterTokenIds(lettersDir: File): IntArray {
    val json = Json.parseToJsonElement(
        File(lettersDir, "letter-embeddings.json").readText()
    ).jsonObject
    return json.requireArray("token_ids").map { it.jsonPrimitive.int }.toIntArray()
}

/**
 * Writes a letter table whose rows are moved by one letter: row i holds the
 * embeddings of letter i+1 (mod 26).  The JSON keeps valid token ids and gets
 * the new checksum, so the native loader accepts it and only the model outputs
 * reveal the moved rows.
 */
internal fun writeMovedLetterTable(sourceDir: File, destinationDir: File) {
    destinationDir.mkdirs()
    val rowsBytes = File(sourceDir, "letter-embeddings.f32").readBytes()
    val infoText = File(sourceDir, "letter-embeddings.json").readText()
    val info = Json.parseToJsonElement(infoText).jsonObject
    val nEmbd = info.requireInt("n_embd")
    val rowBytes = nEmbd * 4
    require(rowsBytes.size == 26 * rowBytes) {
        "letter-embeddings.f32 has ${rowsBytes.size} bytes, expected ${26 * rowBytes}"
    }
    val moved = ByteArray(rowsBytes.size)
    for (letter in 0 until 26) {
        val source = ((letter + 1) % 26) * rowBytes
        rowsBytes.copyInto(
            moved,
            destinationOffset = letter * rowBytes,
            startIndex = source,
            endIndex = source + rowBytes,
        )
    }
    File(destinationDir, "letter-embeddings.f32").writeBytes(moved)
    val oldSha = info.requireString("sha256")
    val newSha = sha256(moved)
    require(infoText.contains(oldSha)) { "letter JSON does not contain its sha256 value" }
    File(destinationDir, "letter-embeddings.json").writeText(infoText.replace(oldSha, newSha))
}

internal fun deleteRecursively(file: File) {
    if (file.isDirectory) {
        file.listFiles()?.forEach(::deleteRecursively)
    }
    file.delete()
}

/**
 * Host build against the CPU-only full-6h reference over all 64 cases: the largest
 * same-word score difference is 0.2587 (case 62, 'CompresserHer'), so the
 * tolerance is 0.52, about twice that.  Scores are matched by word text, not
 * rank, because words at ranks 2-3 may differ in a width-4 beam.
 */
internal const val REFERENCE_SCORE_TOLERANCE = 0.52

/**
 * The full-6h reference and the host build have different top-3 word sets in 2 cases
 * (22 and 46); allow 3 before the comparison fails.
 */
internal const val REFERENCE_WORD_SET_DIFFERENCES_LIMIT = 3

/**
 * When the reference scores its first two words less than this apart, the
 * host build may rank them the other way round. In the fitted-10h reference,
 * case 61 ('edge_long_context') scores The -1.6708 and In -1.6791, a gap of
 * 0.008, and the host build puts In first by 0.016; same-word scores already
 * differ by up to [REFERENCE_SCORE_TOLERANCE] between the builds. Both gaps
 * must be under this for the swap to count as a tie.
 */
internal const val REFERENCE_TOP_TIE_GAP = 0.02

/**
 * Whether [actual] swaps the reference's first two words and both builds
 * score those two words less than [REFERENCE_TOP_TIE_GAP] apart.
 */
internal fun isReferenceTopTie(case: GoldenCase, actual: List<WordScore>): Boolean =
    case.top3.size >= 2 && actual.size >= 2 &&
        actual[0].word == case.top3[1].word &&
        actual[1].word == case.top3[0].word &&
        case.top3[0].logScore - case.top3[1].logScore < REFERENCE_TOP_TIE_GAP &&
        kotlin.math.abs(actual[0].score - actual[1].score) < REFERENCE_TOP_TIE_GAP

/**
 * Why [actual] does not match a reference case under [tolerance], or null
 * when it does: the top word must match, unless the reference's first two
 * words tie (see [REFERENCE_TOP_TIE_GAP]) and the host build swapped them,
 * and every word present in both the expected and actual lists must score
 * within [tolerance] of the reference.
 */
internal fun referenceMismatch(
    case: GoldenCase,
    actual: List<WordScore>,
    tolerance: Double = REFERENCE_SCORE_TOLERANCE,
): String? {
    if (actual.size != case.top3.size) {
        return "different number of words: $actual"
    }
    if (actual[0].word != case.top3[0].word && !isReferenceTopTie(case, actual)) {
        return "top word ${actual[0].word} != ${case.top3[0].word}: $actual"
    }
    val actualByWord = actual.associate { it.word to it.score }
    for (expected in case.top3) {
        val got = actualByWord[expected.word] ?: continue
        val difference = kotlin.math.abs(got - expected.logScore)
        if (difference > tolerance) {
            return "score of '${expected.word}' differs by $difference " +
                "from reference ${expected.logScore} (got $got): $actual"
        }
    }
    return null
}

/** Whether [actual] and the reference case list different top-3 word sets. */
internal fun hasDifferentTop3WordSet(case: GoldenCase, actual: List<WordScore>): Boolean =
    actual.map { it.word }.toSet() != case.top3.map { it.word }.toSet()
