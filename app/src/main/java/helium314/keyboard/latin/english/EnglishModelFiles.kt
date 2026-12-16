// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.english

import android.content.Context
import helium314.keyboard.model.EnglishModel
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * The committed list of model files and their sha256 values, plus the run
 * they came from. The same text is shipped as an asset and copied beside the
 * extracted model so the phone records where the files came from.
 */
internal data class EnglishModelManifest(
    val run: String,
    val sha256: Map<String, String>,
) {
    companion object {
        const val RUN_KEY = "run"

        val REQUIRED_FILES = setOf(
            "model-q6_k.gguf",
            "letter-embeddings.f32",
            "letter-embeddings.json",
        )

        fun parse(text: String): EnglishModelManifest {
            var run: String? = null
            val hashes = linkedMapOf<String, String>()
            for (rawLine in text.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val separator = line.indexOf('=')
                require(separator > 0) { "invalid English model manifest line" }
                val key = line.substring(0, separator).trim()
                val value = line.substring(separator + 1).trim()
                if (key == RUN_KEY) {
                    require(run == null) { "duplicate run in English model manifest" }
                    run = value
                } else {
                    require(key == File(key).name && key.isNotEmpty()) {
                        "invalid English model file name in manifest"
                    }
                    require(key !in hashes) { "duplicate English model file $key in manifest" }
                    require(value.length == 64 && value.all { it.isHexDigit() }) {
                        "invalid sha256 for $key in English model manifest"
                    }
                    hashes[key] = value.lowercase()
                }
            }
            require(!run.isNullOrBlank()) { "English model manifest has no run" }
            require(hashes.keys.containsAll(REQUIRED_FILES)) {
                "English model manifest is missing ${REQUIRED_FILES - hashes.keys}"
            }
            return EnglishModelManifest(run, hashes)
        }

        private fun Char.isHexDigit() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
    }
}

/**
 * Copies the English model assets to the app's no-backup directory on first
 * use, checks their sha256, and opens the model from the copied files.
 *
 * The model is opened from the copied directory only, never straight from the
 * APK assets. All failures are thrown to [ModelDictionary], which logs the
 * failure once without any typed text and falls back to no suggestions.
 */
internal class EnglishModelLoader(
    private val targetDirectory: File,
    private val openAsset: (String) -> InputStream,
    private val openEngine: (gguf: File, lettersDirectory: File) -> EnglishModelEngine,
) {
    fun load(): EnglishModelEngine {
        val manifestBytes = openAsset("$ASSET_DIR/$MANIFEST_FILE").use { it.readBytes() }
        val manifest = EnglishModelManifest.parse(String(manifestBytes, Charsets.UTF_8))
        if (!targetDirectory.isDirectory && !targetDirectory.mkdirs()) {
            throw IOException("could not create ${targetDirectory.name}")
        }

        for ((name, expected) in manifest.sha256) {
            val target = File(targetDirectory, name)
            if (target.isFile && sha256(target) == expected) continue
            val temp = File(targetDirectory, "$name.tmp")
            temp.delete()
            val actual = try {
                copyAndHash(openAsset("$ASSET_DIR/$name"), temp)
            } catch (error: Throwable) {
                temp.delete()
                throw error
            }
            if (actual != expected) {
                temp.delete()
                throw IOException("sha256 mismatch for English model file $name")
            }
            if (target.exists() && !target.delete()) {
                temp.delete()
                throw IOException("could not replace English model file $name")
            }
            if (!temp.renameTo(target)) {
                temp.delete()
                throw IOException("could not move English model file $name")
            }
        }

        writeInfoFile(File(targetDirectory, MANIFEST_FILE), manifestBytes)
        val gguf = File(targetDirectory, MODEL_FILE)
        val letters = File(targetDirectory, LETTERS_F32)
        if (!gguf.isFile || !letters.isFile) {
            throw IOException("English model files are incomplete")
        }
        return openEngine(gguf, targetDirectory)
    }

    private fun writeInfoFile(destination: File, content: ByteArray) {
        if (destination.isFile) {
            val existing = try {
                destination.readBytes()
            } catch (_: IOException) {
                null
            }
            if (existing != null && existing.contentEquals(content)) return
        }
        val temp = File(destination.parentFile, "${destination.name}.tmp")
        temp.writeBytes(content)
        if (destination.exists() && !destination.delete()) {
            temp.delete()
            throw IOException("could not replace English model info file")
        }
        if (!temp.renameTo(destination)) {
            temp.delete()
            throw IOException("could not move English model info file")
        }
    }

    companion object {
        const val ASSET_DIR = "english_model"
        const val MANIFEST_FILE = "english-model.txt"
        const val MODEL_FILE = "model-q6_k.gguf"
        const val LETTERS_F32 = "letter-embeddings.f32"
        const val LETTERS_JSON = "letter-embeddings.json"
        const val TARGET_DIR = "english_model"

        fun forContext(context: Context): EnglishModelLoader {
            val appContext = context.applicationContext ?: context
            return EnglishModelLoader(
                targetDirectory = File(appContext.noBackupFilesDir, TARGET_DIR),
                openAsset = { path -> appContext.assets.open(path) },
                openEngine = { gguf, letters ->
                    NativeEnglishModelEngine(EnglishModel(gguf.absolutePath, letters.absolutePath))
                },
            )
        }

        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().toHex()
        }

        private fun copyAndHash(input: InputStream, target: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            input.use { source ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                }
            }
            return digest.digest().toHex()
        }

        private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
    }
}
