// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import android.content.Context
import io.github.appleboblin.zhuyin.BundledLexicon
import io.github.appleboblin.zhuyin.UserDictionaryStore
import io.github.appleboblin.zhuyin.ZhuyinLexicon
import io.github.appleboblin.zhuyin.android.SqliteUserDictionaryStore
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.ZhuyinMigration
import java.io.File
import java.io.FileInputStream
import java.nio.channels.FileChannel
import java.nio.file.Files

/**
 * Process-wide holder for the Zhuyin dictionary and the user dictionary store.
 *
 * The dictionary and next-word table are bundled as assets. On first use they
 * are extracted to `filesDir/zhuyin/<data version>/` and the dictionary is
 * memory-mapped, so the 12 MB table stays off the heap. [BundledLexicon] loads
 * the table and starts the next-word warmup itself.
 *
 * Tests inject a fake [ZhuyinLexicon] and an in-memory store with
 * [ZhuyinEngine] directly, or set [instanceForTesting].
 */
class ZhuyinEngine private constructor(
    val lexicon: ZhuyinLexicon,
    store: UserDictionaryStore?,
    private val dictionaryChannel: FileChannel?
) {
    /** The store, replaced while its databases are copied or restored. */
    @Volatile
    var store: UserDictionaryStore? = store
        private set

    /** Closes the store's databases so their files can be copied or replaced. */
    fun closeStore() {
        store?.close()
        store = null
    }

    /** Opens the store again after a backup or restore touched its databases. */
    fun openStore(context: Context) {
        store?.close()
        store = SqliteUserDictionaryStore(context.applicationContext, ZhuyinMigration.NEW_DATABASE)
    }

    companion object {
        private const val TAG = "ZhuyinEngine"
        private const val ASSET_DIR = "zhuyin"
        private const val FILES_DIR = "zhuyin"
        private const val DICTIONARY = "zhuyin_cedict.tsv"
        private const val NEXT_WORDS = "next_word.tsv"
        private const val MARKER = ".complete"

        /**
         * Bump when the bundled data changes. The directory name includes it,
         * so an app update extracts the new files instead of reusing old ones.
         *
         * The files are generated from the `zhuyin-engine` submodule's `data/`
         * at build time (see the CopyZhuyinAssets task in app/build.gradle.kts),
         * so bump this together with any submodule pin that changes `data/`.
         */
        const val DATA_VERSION = 1

        /** Test hook: when set, [get] returns this engine instead of loading assets. */
        @Volatile
        var instanceForTesting: ZhuyinEngine? = null

        @Volatile
        private var processInstance: ZhuyinEngine? = null

        /** Test hook: the engine [get] would return, or null, without loading one. */
        fun loadedEngineForTesting(): ZhuyinEngine? = instanceForTesting ?: processInstance

        /**
         * Closes the process engine's store so a backup or restore can copy or
         * replace its database file. Returns whether a store was open;
         * [openProcessStore] opens it again.
         */
        internal fun closeProcessStore(): Boolean {
            val engine = processInstance ?: return false
            engine.closeStore()
            return true
        }

        /** Opens the process engine's store again after [closeProcessStore]. */
        internal fun openProcessStore(context: Context) {
            processInstance?.openStore(context)
        }

        fun get(context: Context): ZhuyinEngine {
            instanceForTesting?.let { return it }
            processInstance?.let { return it }
            return synchronized(this) {
                processInstance ?: load(context.applicationContext).also { processInstance = it }
            }
        }

        /**
         * Clears what Zhuyin learned from picks and next words, keeping the
         * user's own word list. Called when HeliBoard's "Personalized
         * suggestions" setting is off.
         *
         * This runs on every settings load, also for users who never type
         * Zhuyin, so it must not load the engine. It uses the process engine
         * if one is loaded, and otherwise opens the store the next load would
         * use.
         */
        fun clearLearning(context: Context) {
            helium314.keyboard.latin.dictionary.history.AutoCorrectUndoHistory.clear(context)
            try {
                val loaded = instanceForTesting ?: processInstance
                if (loaded != null) {
                    loaded.store?.clearLearning()
                    return
                }
                // A locked first start cannot see the database, so retry the rename that
                // load() would do before opening the store.
                ZhuyinMigration.migrateDatabase(context)
                if (!context.getDatabasePath(ZhuyinMigration.NEW_DATABASE).exists()) return
                SqliteUserDictionaryStore(context, ZhuyinMigration.NEW_DATABASE).use {
                    it.clearLearning()
                }
            } catch (error: Throwable) {
                Log.e(TAG, "Cannot clear Zhuyin learning", error)
            }
        }

        /** Creates an engine over a test lexicon and store. */
        fun forTesting(
            lexicon: ZhuyinLexicon,
            store: UserDictionaryStore? = null
        ): ZhuyinEngine = ZhuyinEngine(lexicon, store, null)

        private fun load(context: Context): ZhuyinEngine {
            val directory = extractData(context)
            val dictionary = File(directory, DICTIONARY)
            val nextWords = File(directory, NEXT_WORDS)
            val channel = FileInputStream(dictionary).channel
            try {
                val mapped = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size())
                val lexicon = BundledLexicon(mapped) {
                    Files.newInputStream(nextWords.toPath())
                }
                // The store is in credential storage, so this is the first point after a locked
                // phone was unlocked where the old database can be renamed.
                ZhuyinMigration.migrateDatabase(context)
                val store = SqliteUserDictionaryStore(context, ZhuyinMigration.NEW_DATABASE)
                Log.i(TAG, "Loaded ${dictionary.length()} byte dictionary from $directory")
                return ZhuyinEngine(lexicon, store, channel)
            } catch (error: Throwable) {
                channel.close()
                throw error
            }
        }

        /**
         * Copies the data assets into the versioned directory once, then
         * returns it. A marker written after the last copy means a killed
         * first run extracts again rather than using half a dictionary.
         */
        private fun extractData(context: Context): File {
            val directory = File(context.filesDir, "$FILES_DIR/v$DATA_VERSION")
            val marker = File(directory, MARKER)
            if (marker.isFile) return directory

            directory.mkdirs()
            for (name in listOf(DICTIONARY, NEXT_WORDS)) {
                val target = File(directory, name)
                val temporary = File(directory, "$name.tmp")
                context.assets.open("$ASSET_DIR/$name").use { input ->
                    temporary.outputStream().use { output -> input.copyTo(output) }
                }
                if (target.exists() && !target.delete()) {
                    throw IllegalStateException("Cannot replace $target")
                }
                if (!temporary.renameTo(target)) {
                    throw IllegalStateException("Cannot write $target")
                }
            }
            marker.writeText(DATA_VERSION.toString())
            return directory
        }

        /** Closes the process-wide engine and clears the test hook. Only for tests. */
        fun resetForTesting() {
            instanceForTesting = null
            synchronized(this) {
                processInstance?.store?.close()
                processInstance = null
            }
        }
    }
}
