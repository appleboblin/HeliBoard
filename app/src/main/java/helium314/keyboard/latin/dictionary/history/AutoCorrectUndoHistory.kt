// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictionary.history

import android.content.Context
import android.util.Base64
import helium314.keyboard.latin.utils.Log
import java.io.File
import java.util.Locale

/**
 * Counts how often the owner undid the same autocorrection, typed word -> corrected
 * word, ignoring case. After [UNDO_LIMIT] undos the pair is no longer autocorrected;
 * after [UNBLOCK_PICK_LIMIT] manual picks of the blocked correction the pair is
 * allowed to autocorrect again with a fresh undo count.
 *
 * The counts live in the app's no-backup directory (`noBackupFilesDir`), as the
 * typing log does, so Android backup and device transfer leave them out, and
 * HeliBoard's own settings backup only walks `filesDir` so it never sees this file
 * either. Each instance keeps a small in-memory copy; [clear] deletes the file and
 * bumps a generation under one shared lock with every reload, so live instances
 * reload an empty copy on their next use.
 */
class AutoCorrectUndoHistory(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val file: File? = undoFile(appContext)
    private val counts = HashMap<Pair<String, String>, Counts>()
    private var loaded = false
    private var loadedGeneration = -1L

    private class Counts(var undos: Int = 0, var picks: Int = 0)

    /** Records one more undo of [typedWord] -> [correctedWord], capped at the limit. */
    fun recordUndo(typedWord: String, correctedWord: String) {
        val key = pairKey(typedWord, correctedWord) ?: return
        synchronized(lock) {
            if (!ensureLoadedLocked()) return
            val entry = counts[key]
            if (entry == null) {
                counts[key] = Counts(undos = 1)
            } else {
                if (entry.undos >= UNDO_LIMIT) return
                entry.undos++
                entry.picks = 0
            }
            saveLocked()
        }
    }

    /** Whether [typedWord] -> [correctedWord] has been undone enough times to stop autocorrecting it. */
    fun isBlocked(typedWord: String, correctedWord: String): Boolean {
        val key = pairKey(typedWord, correctedWord) ?: return false
        synchronized(lock) {
            if (!ensureLoadedLocked()) return false
            return (counts[key]?.undos ?: 0) >= UNDO_LIMIT
        }
    }

    /**
     * Records that the owner picked a blocked [correctedWord] for [typedWord] from the
     * strip. On the [UNBLOCK_PICK_LIMIT]th pick the pair is unblocked and its undo
     * count starts from zero again.
     */
    fun recordBlockedPick(typedWord: String, correctedWord: String) {
        val key = pairKey(typedWord, correctedWord) ?: return
        synchronized(lock) {
            if (!ensureLoadedLocked()) return
            val entry = counts[key] ?: return
            if (entry.undos < UNDO_LIMIT) return
            entry.picks++
            if (entry.picks >= UNBLOCK_PICK_LIMIT) {
                counts.remove(key)
            }
            saveLocked()
        }
    }

    private fun pairKey(typedWord: String, correctedWord: String): Pair<String, String>? {
        if (typedWord.isEmpty() || correctedWord.isEmpty()) return null
        return typedWord.lowercase(Locale.ROOT) to correctedWord.lowercase(Locale.ROOT)
    }

    private fun ensureLoadedLocked(): Boolean {
        val generation = clearGeneration
        if (loaded && loadedGeneration == generation) return true
        val loadedCounts = HashMap<Pair<String, String>, Counts>()
        val f = file
        if (f != null && f.isFile) {
            try {
                f.readLines(Charsets.UTF_8).forEach { line ->
                    if (line.isBlank()) return@forEach
                    val parts = line.split('\t')
                    if (parts.size != 3 && parts.size != 4) return@forEach
                    val typed = decode(parts[0]) ?: return@forEach
                    val corrected = decode(parts[1]) ?: return@forEach
                    val undos = parts[2].toIntOrNull() ?: return@forEach
                    val picks = if (parts.size == 4) parts[3].toIntOrNull() ?: return@forEach else 0
                    if (undos > 0 || picks > 0) loadedCounts[typed to corrected] = Counts(undos, picks)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not read autocorrect undo counts", e)
                return false
            }
        }
        counts.clear()
        counts.putAll(loadedCounts)
        loaded = true
        loadedGeneration = generation
        return true
    }

    private fun saveLocked() {
        val f = file ?: return
        try {
            f.parentFile?.mkdirs()
            val text = buildString {
                for ((pair, entry) in counts) {
                    val typed = encode(pair.first)
                    val corrected = encode(pair.second)
                    append(typed).append('\t').append(corrected).append('\t')
                        .append(entry.undos).append('\t').append(entry.picks).append('\n')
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
        private const val UNBLOCK_PICK_LIMIT = 3

        private val lock = Any()
        private var clearGeneration = 0L

        /** Deletes all undo counts and makes every live history reload an empty one. */
        @JvmStatic
        fun clear(context: Context) {
            val appContext = context.applicationContext ?: context
            synchronized(lock) {
                try {
                    val f = undoFile(appContext)
                    if (f != null) {
                        f.delete()
                        File(f.parentFile, f.name + ".tmp").delete()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Could not clear autocorrect undo counts", e)
                } finally {
                    clearGeneration++
                }
            }
        }

        private fun undoFile(context: Context): File? = try {
            val appContext = context.applicationContext ?: context
            File(appContext.noBackupFilesDir, FILE_NAME)
        } catch (e: Exception) {
            null
        }
    }
}
