// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictionary.history

import android.content.Context
import android.util.Base64
import helium314.keyboard.latin.utils.Log
import java.io.File
import java.util.Locale

/**
 * Counts how often the owner undid the same autocorrection, typed word -> corrected
 * word, ignoring case. After [UNDO_LIMIT] undos the pair is no longer autocorrected.
 *
 * The counts live in the app's private files directory next to the user history
 * dictionary, in a file the settings backup does not include. Each instance keeps
 * a small in-memory copy; [clear] deletes the file and tells live instances to
 * reload on their next use.
 */
class AutoCorrectUndoHistory(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val file: File? = undoFile(appContext)
    private val counts = HashMap<Pair<String, String>, Int>()
    private var loaded = false
    private var loadedGeneration = -1L

    /** Records one more undo of [typedWord] -> [correctedWord], capped at the limit. */
    fun recordUndo(typedWord: String, correctedWord: String) {
        val key = pairKey(typedWord, correctedWord) ?: return
        synchronized(this) {
            ensureLoadedLocked()
            val current = counts[key] ?: 0
            if (current >= UNDO_LIMIT) return
            counts[key] = current + 1
            saveLocked()
        }
    }

    /** Whether [typedWord] -> [correctedWord] has been undone enough times to stop autocorrecting it. */
    fun isBlocked(typedWord: String, correctedWord: String): Boolean {
        val key = pairKey(typedWord, correctedWord) ?: return false
        synchronized(this) {
            ensureLoadedLocked()
            return (counts[key] ?: 0) >= UNDO_LIMIT
        }
    }

    private fun pairKey(typedWord: String, correctedWord: String): Pair<String, String>? {
        if (typedWord.isEmpty() || correctedWord.isEmpty()) return null
        return typedWord.lowercase(Locale.ROOT) to correctedWord.lowercase(Locale.ROOT)
    }

    private fun ensureLoadedLocked() {
        val generation = clearGeneration
        if (loaded && loadedGeneration == generation) return
        counts.clear()
        loaded = true
        loadedGeneration = generation
        val f = file ?: return
        if (!f.isFile) return
        try {
            f.readLines(Charsets.UTF_8).forEach { line ->
                if (line.isBlank()) return@forEach
                val parts = line.split('\t')
                if (parts.size != 3) return@forEach
                val typed = decode(parts[0]) ?: return@forEach
                val corrected = decode(parts[1]) ?: return@forEach
                val count = parts[2].toIntOrNull() ?: return@forEach
                if (count > 0) counts[typed to corrected] = count
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read autocorrect undo counts", e)
        }
    }

    private fun saveLocked() {
        val f = file ?: return
        try {
            f.parentFile?.mkdirs()
            val text = buildString {
                for ((pair, count) in counts) {
                    val typed = encode(pair.first)
                    val corrected = encode(pair.second)
                    append(typed).append('\t').append(corrected).append('\t').append(count).append('\n')
                }
            }
            val temp = File(f.parentFile, f.name + ".tmp")
            temp.writeText(text, Charsets.UTF_8)
            if (!temp.renameTo(f)) {
                f.writeText(text, Charsets.UTF_8)
                temp.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not write autocorrect undo counts", e)
        }
    }

    private fun encode(value: String): String =
        Base64.encodeToString(value.toByteArray(Charsets.UTF_8), Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)

    private fun decode(value: String): String? = try {
        String(Base64.decode(value, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING), Charsets.UTF_8)
    } catch (e: IllegalArgumentException) {
        null
    }

    companion object {
        private const val TAG = "AutoCorrectUndoHistory"
        private const val FILE_NAME = "autocorrect_undo_counts.txt"
        private const val UNDO_LIMIT = 3

        @Volatile
        private var clearGeneration = 0L

        /** Deletes all undo counts and makes every live history reload an empty one. */
        @JvmStatic
        fun clear(context: Context) {
            clearGeneration++
            val appContext = context.applicationContext ?: context
            val f = undoFile(appContext) ?: return
            try {
                f.delete()
                File(f.parentFile, f.name + ".tmp").delete()
            } catch (e: Exception) {
                Log.w(TAG, "Could not clear autocorrect undo counts", e)
            }
        }

        private fun undoFile(context: Context): File? = try {
            val dir = context.applicationContext?.filesDir ?: context.filesDir
            dir?.let { File(it, FILE_NAME) }
        } catch (e: Exception) {
            null
        }
    }
}
