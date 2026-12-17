// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.model

import java.io.File

/**
 * One tap's blended letters: the token ids of its nearest letter pieces and
 * their weights (summing to 1). The native layer blends the letter rows into
 * the input embedding it feeds to llama.cpp.
 */
class Tap(val letterIds: IntArray, val weights: FloatArray) {
    init {
        require(letterIds.size == weights.size) {
            "a tap has ${letterIds.size} letter ids but ${weights.size} weights"
        }
        require(letterIds.isNotEmpty()) { "a tap needs at least one letter" }
    }
}

/** The model input up to `<typed_end>`, with zeros at [tapPositions]. */
class Prompt internal constructor(
    val inputIds: IntArray,
    val tapPositions: IntArray,
    internal val taps: List<Tap>,
)

/** One word the model suggests, with its beam log-score. */
data class WordScore(val word: String, val score: Double)

/**
 * Runs the exported English model through llama.cpp.
 *
 * Calls are synchronized and meant to be made from one worker thread. Use
 * [close] to free the native model, context and buffers.
 */
class EnglishModel @JvmOverloads constructor(
    ggufPath: String,
    letterEmbeddingsDir: String? = null,
    threads: Int = 0,
) : AutoCloseable {
    @Volatile
    private var handle: Long = 0L
    private val letterTokenIds: IntArray

    val nEmbd: Int
    val nVocab: Int
    val bosToken: Int
    val eosToken: Int
    val typedStartToken: Int
    val typedEndToken: Int

    init {
        NativeLibrary.load()
        val gguf = File(ggufPath)
        require(gguf.isFile) { "model file not found: $ggufPath" }
        val lettersDir = if (letterEmbeddingsDir != null) {
            File(letterEmbeddingsDir)
        } else {
            gguf.absoluteFile.parentFile
        }
        requireNotNull(lettersDir) { "model file has no parent directory: $ggufPath" }
        val letters = File(lettersDir, "letter-embeddings.f32")
        val lettersJson = File(lettersDir, "letter-embeddings.json")
        require(letters.isFile) { "letter embeddings not found: $letters" }
        require(lettersJson.isFile) { "letter embeddings JSON not found: $lettersJson" }
        require(threads >= 0) { "threads must not be negative" }

        val opened = nativeOpen(gguf.absolutePath, lettersDir.absolutePath, CONTEXT_SIZE, threads)
        check(opened != 0L) { "could not open model $ggufPath" }
        handle = opened
        nEmbd = nativeNEmbd(opened)
        nVocab = nativeNVocab(opened)
        bosToken = nativeBosToken(opened)
        eosToken = nativeEosToken(opened)
        typedStartToken = nativeTypedStartToken(opened)
        typedEndToken = nativeTypedEndToken(opened)
        letterTokenIds = nativeLetterTokenIds(opened)
        check(letterTokenIds.size == 26) {
            "letter embeddings have ${letterTokenIds.size} token ids instead of 26"
        }
    }

    /** Blends a tap at ([x], [y]) in the model's qwerty units into its 4 nearest letters. */
    @Synchronized
    fun tap(x: Float, y: Float): Tap {
        requireOpen()
        return QwertyTapBlend.blend(x, y, letterTokenIds)
    }

    /** Token ids from llama.cpp's tokenizer, without BOS or EOS. */
    @Synchronized
    fun tokenize(text: String): IntArray {
        val current = requireOpen()
        return nativeTokenize(current, text.toByteArray(Charsets.UTF_8))
    }

    /**
     * Builds the training frame: BOS, [contextIds], `<typed_start>`, one zero
     * per tap and `<typed_end>`, keeping at most the first [MAX_TAPS] taps.
     */
    @Synchronized
    fun prompt(contextIds: IntArray, taps: List<Tap> = emptyList()): Prompt {
        requireOpen()
        val keptTaps = taps.take(MAX_TAPS)
        val length = contextIds.size + keptTaps.size + 3
        require(length <= CONTEXT_SIZE) {
            "a prompt with ${contextIds.size} context tokens and ${keptTaps.size} taps " +
                "does not fit a context of $CONTEXT_SIZE"
        }
        require(length + MAX_WORD_TOKENS + 1 <= CONTEXT_SIZE) {
            "a prompt with ${contextIds.size} context tokens and ${keptTaps.size} taps " +
                "leaves no room for a word of up to $MAX_WORD_TOKENS tokens in a context of $CONTEXT_SIZE"
        }
        val ids = IntArray(length)
        ids[0] = bosToken
        contextIds.copyInto(ids, 1)
        ids[1 + contextIds.size] = typedStartToken
        val tapStart = 2 + contextIds.size
        ids[tapStart + keptTaps.size] = typedEndToken
        return Prompt(
            inputIds = ids,
            tapPositions = IntArray(keptTaps.size) { tapStart + it },
            taps = keptTaps,
        )
    }

    /** The most likely whole words after [prompt], best first. */
    @Synchronized
    fun words(
        prompt: Prompt,
        top: Int = 3,
        beam: Int = 4,
        maxWordTokens: Int = 12,
    ): List<WordScore> {
        val current = requireOpen()
        require(top > 0) { "top must be positive" }
        require(beam > 0) { "beam must be positive" }
        require(maxWordTokens > 0) { "maxWordTokens must be positive" }
        require(prompt.inputIds.size + maxWordTokens + 1 <= CONTEXT_SIZE) {
            "a prompt with ${prompt.inputIds.size} tokens leaves no room for a word of " +
                "up to $maxWordTokens tokens in a context of $CONTEXT_SIZE"
        }
        require(prompt.tapPositions.size == prompt.taps.size) {
            "prompt has ${prompt.tapPositions.size} tap positions but ${prompt.taps.size} taps"
        }
        val offsets = IntArray(prompt.taps.size + 1)
        var total = 0
        for ((index, tap) in prompt.taps.withIndex()) {
            require(tap.letterIds.size == tap.weights.size) {
                "tap $index has mismatched letter ids and weights"
            }
            offsets[index] = total
            total += tap.letterIds.size
        }
        offsets[prompt.taps.size] = total
        val flatIds = IntArray(total)
        val flatWeights = FloatArray(total)
        var cursor = 0
        for (tap in prompt.taps) {
            tap.letterIds.copyInto(flatIds, cursor)
            tap.weights.copyInto(flatWeights, cursor)
            cursor += tap.letterIds.size
        }
        return nativeWords(
            current,
            prompt.inputIds,
            prompt.tapPositions,
            offsets,
            flatIds,
            flatWeights,
            top,
            beam,
            maxWordTokens,
        ).map { it.toWordScore() }
    }

    @Synchronized
    fun words(
        contextIds: IntArray,
        taps: List<Tap> = emptyList(),
        top: Int = 3,
        beam: Int = 4,
        maxWordTokens: Int = 12,
    ): List<WordScore> = words(prompt(contextIds, taps), top, beam, maxWordTokens)

    /**
     * Tokenizes [contextText], keeps its last [contextTokens] tokens, and runs
     * the word search with [taps]. The default of 32 matches the training
     * context window.
     */
    @Synchronized
    fun suggest(
        contextText: String,
        taps: List<Tap> = emptyList(),
        top: Int = 3,
        beam: Int = 4,
        maxWordTokens: Int = 12,
        contextTokens: Int = 32,
    ): List<WordScore> {
        requireOpen()
        require(contextTokens > 0) { "contextTokens must be positive" }
        val all = tokenize(contextText)
        val contextIds = if (all.size > contextTokens) {
            all.copyOfRange(all.size - contextTokens, all.size)
        } else {
            all
        }
        return words(prompt(contextIds, taps), top, beam, maxWordTokens)
    }

    /** Decodes token ids through the same native word path as [words]. */
    @Synchronized
    internal fun decodeWord(tokenIds: IntArray): String {
        val current = requireOpen()
        return String(nativeDecodeWord(current, tokenIds).bytes, Charsets.UTF_8)
    }

    /** Total positions decoded by this model, for checking prefix reuse. */
    val fedPositions: Long
        get() = synchronized(this) { nativeFedPositions(requireOpen()) }

    /**
     * Asks a [words] call running on another thread to stop at its next step.
     * Call only while the model is open; [close] must not race it.
     */
    fun cancelSearch() {
        val current = handle
        if (current != 0L) {
            nativeCancelSearch(current)
        }
    }

    @Synchronized
    override fun close() {
        val current = handle
        if (current != 0L) {
            handle = 0L
            nativeClose(current)
        }
    }

    private fun requireOpen(): Long {
        val current = handle
        check(current != 0L) { "EnglishModel is closed" }
        return current
    }

    private external fun nativeOpen(
        ggufPath: String,
        lettersDir: String,
        nCtx: Int,
        threads: Int,
    ): Long

    private external fun nativeClose(handle: Long)
    private external fun nativeNEmbd(handle: Long): Int
    private external fun nativeNVocab(handle: Long): Int
    private external fun nativeBosToken(handle: Long): Int
    private external fun nativeEosToken(handle: Long): Int
    private external fun nativeTypedStartToken(handle: Long): Int
    private external fun nativeTypedEndToken(handle: Long): Int
    private external fun nativeLetterTokenIds(handle: Long): IntArray
    private external fun nativeTokenize(handle: Long, text: ByteArray): IntArray
    private external fun nativeWords(
        handle: Long,
        inputIds: IntArray,
        tapPositions: IntArray,
        tapOffsets: IntArray,
        flatLetterIds: IntArray,
        flatWeights: FloatArray,
        top: Int,
        beam: Int,
        maxWordTokens: Int,
    ): Array<NativeWord>
    private external fun nativeDecodeWord(handle: Long, tokenIds: IntArray): NativeWord
    private external fun nativeFedPositions(handle: Long): Long
    private external fun nativeCancelSearch(handle: Long)

    private companion object {
        const val CONTEXT_SIZE = 256
        const val MAX_TAPS = 24
        const val MAX_WORD_TOKENS = 12
    }
}

internal class NativeWord(val bytes: ByteArray, val score: Double) {
    fun toWordScore() = WordScore(String(bytes, Charsets.UTF_8), score)
}

internal object NativeLibrary {
    private fun createLoader() = ModelLibraryLoader(
        hasRequiredCpuFeatures = CpuFeatures::hasRequiredFeatures,
        loadNamedLibrary = { System.loadLibrary(it) },
        loadHostLibrary = { System.load(it) },
    )

    /** Replaced only by tests to fake the CPU check or record library loads. */
    @Volatile
    internal var loader: ModelLibraryLoader = createLoader()

    fun load() = loader.load()
}
