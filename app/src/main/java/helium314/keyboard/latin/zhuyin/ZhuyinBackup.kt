// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import android.content.Context
import helium314.keyboard.latin.common.FileUtils
import helium314.keyboard.latin.utils.ZhuyinMigration
import io.github.appleboblin.zhuyin.android.SqliteUserDictionaryStore
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The Zhuyin word list in HeliBoard's Settings backup.
 *
 * The word list and the learned picks live in separate databases, so the
 * backup adds only `zhuyin_user_dictionary.db`; `zhuyin_learning.db` stays out,
 * both here and in Android's own backup rules.
 */
object ZhuyinBackup {
    const val WORD_LIST_DATABASE = ZhuyinMigration.NEW_DATABASE
    const val LEARNING_DATABASE = SqliteUserDictionaryStore.LEARNING_DATABASE_NAME

    private const val RESTORED_SUFFIX = "_restored"
    private const val OLD_SUFFIX = "_old"
    private val SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")

    /**
     * Adds the word list database to [zip]. The store is closed first so SQLite
     * has written everything to the main file, and opened again afterwards.
     */
    fun addToBackup(context: Context, zip: ZipOutputStream) {
        val wasOpen = ZhuyinEngine.closeProcessStore()
        try {
            val database = context.getDatabasePath(WORD_LIST_DATABASE)
            if (!database.isFile) return
            zip.putNextEntry(ZipEntry(WORD_LIST_DATABASE))
            database.inputStream().buffered().use { it.copyTo(zip, 1024) }
            zip.closeEntry()
        } finally {
            if (wasOpen) ZhuyinEngine.openProcessStore(context)
        }
    }

    /**
     * Saves a backup entry for [applyRestore]. Returns whether [name] was the
     * word list; the learning database and other entries are left alone.
     */
    fun readRestoreEntry(context: Context, name: String, input: InputStream): Boolean {
        if (name != WORD_LIST_DATABASE) return false
        FileUtils.copyStreamToNewFile(input, restoredFile(context))
        return true
    }

    /**
     * Replaces the word list with the one read from the backup, if there is
     * one. The engine's store is closed around the swap and reopened on the
     * restored file, so a running keyboard sees the restored words. A failed
     * swap puts the old database back.
     */
    fun applyRestore(context: Context) {
        val restored = restoredFile(context)
        if (!restored.isFile) return

        val database = context.getDatabasePath(WORD_LIST_DATABASE)
        val old = File(database.path + OLD_SUFFIX)
        val wasOpen = ZhuyinEngine.closeProcessStore()
        var oldMoved = false
        var installed = false
        try {
            database.parentFile?.mkdirs()
            deleteDatabaseFiles(old)
            if (database.isFile) {
                if (!database.renameTo(old))
                    throw IllegalStateException("Cannot move $database")
                oldMoved = true
            }
            moveDatabaseFiles(database, old)
            if (!restored.renameTo(database))
                throw IllegalStateException("Cannot replace $database")
            installed = true
            if (wasOpen) ZhuyinEngine.openProcessStore(context)
            deleteDatabaseFiles(old)
        } catch (error: Throwable) {
            if (installed) deleteDatabaseFiles(database)
            if (oldMoved) {
                if (!old.renameTo(database))
                    error.addSuppressed(IllegalStateException("Cannot put $database back"))
                moveDatabaseFiles(old, database)
            }
            if (wasOpen) {
                try {
                    ZhuyinEngine.openProcessStore(context)
                } catch (reopen: Throwable) {
                    error.addSuppressed(reopen)
                }
            }
            throw error
        } finally {
            restored.delete()
        }
    }

    /** Drops a word list entry from an archive that failed before it was applied. */
    fun clearPendingRestore(context: Context) {
        restoredFile(context).delete()
    }

    private fun restoredFile(context: Context): File =
        context.getDatabasePath(WORD_LIST_DATABASE + RESTORED_SUFFIX)

    private fun moveDatabaseFiles(from: File, to: File) {
        SIDECAR_SUFFIXES.forEach { suffix ->
            val source = File(from.path + suffix)
            if (source.isFile) source.renameTo(File(to.path + suffix))
        }
    }

    private fun deleteDatabaseFiles(database: File) {
        database.delete()
        SIDECAR_SUFFIXES.forEach { File(database.path + it).delete() }
    }
}
