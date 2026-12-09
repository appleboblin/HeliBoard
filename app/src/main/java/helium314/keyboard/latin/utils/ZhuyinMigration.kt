// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.common.Constants.Separators
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsSubtype.Companion.toSettingsSubtype
import java.io.File

/**
 * One-time move from the old Bopomofo names to Zhuyin.
 *
 * The keyboard used to be called Bopomofo in its package, layout files and settings. Renaming the
 * layout would otherwise disable it, lose the selected language and start a new, empty user
 * dictionary, so this runs once on the first start after the update:
 * - enabled, selected, additional and per-app subtypes get the new layout names;
 * - default layout settings get the new names.
 *
 * The user dictionary database is renamed, unless the Zhuyin one already exists. That part is not
 * covered by the run-once flag: on a locked phone the first start runs in direct boot, where the
 * credential storage holding the database is not available yet. `ZhuyinEngine` calls
 * [migrateDatabase] again right before it opens the store, once the storage can be read.
 *
 * The old names below are the only Bopomofo names left in the app.
 */
object ZhuyinMigration {
    private const val TAG = "ZhuyinMigration"
    internal const val PREF_MIGRATED = "zhuyin_rename_migrated"
    internal const val OLD_DATABASE = "bopomofo_user_dictionary.db"
    internal const val NEW_DATABASE = "zhuyin_user_dictionary.db"

    private data class LayoutRename(val from: String, val to: String)

    private val LAYOUTS = mapOf(
        LayoutType.MAIN to LayoutRename("bopomofo", "zhuyin"),
        LayoutType.SYMBOLS to LayoutRename("bopomofo_symbols", "zhuyin_symbols"),
        LayoutType.MORE_SYMBOLS to LayoutRename("bopomofo_symbols_shift", "zhuyin_symbols_shift"),
        LayoutType.FUNCTIONAL to LayoutRename("functional_keys_bopomofo", "functional_keys_zhuyin"),
    )

    fun migrate(context: Context) {
        val prefs = context.prefs()
        // Deliberately before the run-once check: a direct-boot start on a locked phone cannot see
        // the database, so this has to be retried even after the settings part has run.
        migrateDatabase(context)
        if (prefs.getBoolean(PREF_MIGRATED, false)) return

        val subtypesChanged = migrateSubtypeSettings(prefs)
        migrateDefaultLayouts(prefs)
        // Commit before the update's first start can kill the process (HeliBoard restarts itself
        // once after a reinstall), so a killed first start does not rerun the migration half way.
        prefs.edit(commit = true) { putBoolean(PREF_MIGRATED, true) }

        // On app start this runs before SubtypeSettings.init, which then reads the new values.
        // The reload is for a call after initialization, such as the migration test.
        if (subtypesChanged && RichInputMethodManager.isInitialized())
            SubtypeSettings.reloadEnabledSubtypes(context)
    }

    /** Renames the old database if it is visible and no Zhuyin database exists yet. */
    internal fun migrateDatabase(context: Context) {
        val oldDatabase = context.getDatabasePath(OLD_DATABASE)
        if (!oldDatabase.isFile) return
        val newDatabase = context.getDatabasePath(NEW_DATABASE)
        if (newDatabase.exists()) return
        newDatabase.parentFile?.mkdirs()
        if (!oldDatabase.renameTo(newDatabase)) {
            Log.w(TAG, "could not rename $oldDatabase to $newDatabase")
            return
        }
        // A database that was open when the update happened can still have its journal files.
        for (suffix in listOf("-wal", "-shm", "-journal")) {
            val oldFile = File(oldDatabase.path + suffix)
            if (oldFile.isFile) oldFile.renameTo(File(newDatabase.path + suffix))
        }
    }

    private fun migrateSubtypeSettings(prefs: SharedPreferences): Boolean {
        var changed = false
        val editor = prefs.edit()
        val keys = mutableSetOf(
            Settings.PREF_ENABLED_SUBTYPES,
            Settings.PREF_SELECTED_SUBTYPE,
            Settings.PREF_ADDITIONAL_SUBTYPES,
        )
        keys += prefs.all.keys.filter { it.startsWith(Settings.PREF_SAVED_APP_SUBTYPE_PREFIX) }
        for (key in keys) {
            val oldValue = prefs.getString(key, null) ?: continue
            val newValue = migrateSubtypePref(oldValue)
            if (newValue != oldValue) {
                editor.putString(key, newValue)
                changed = true
            }
        }
        editor.commit()
        return changed
    }

    private fun migrateSubtypePref(value: String): String {
        var changed = false
        val migrated = value.split(Separators.SETS).joinToString(Separators.SETS) { entry ->
            if (entry.isEmpty()) return@joinToString entry
            val subtype = entry.toSettingsSubtype()
            var migratedSubtype = subtype
            for ((type, rename) in LAYOUTS) {
                if (migratedSubtype.layoutName(type) == rename.from)
                    migratedSubtype = migratedSubtype.withLayout(type, rename.to)
            }
            if (migratedSubtype == subtype) entry
            else {
                changed = true
                migratedSubtype.toPref()
            }
        }
        return if (changed) migrated else value
    }

    private fun migrateDefaultLayouts(prefs: SharedPreferences) {
        val editor = prefs.edit()
        for ((type, rename) in LAYOUTS) {
            val key = Settings.PREF_LAYOUT_PREFIX + type.name
            if (prefs.getString(key, null) == rename.from) editor.putString(key, rename.to)
        }
        editor.commit()
    }
}
