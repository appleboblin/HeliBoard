// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.typinglog

import android.content.Context
import helium314.keyboard.latin.settings.SettingsValues
import java.io.File

/**
 * The process-wide [TypingLog], and the one place that decides whether a field
 * may be recorded at all.
 *
 * The switch is off by default, and off also means [NoOpTypingLog]: nothing is
 * written, no database is opened, and no queue grows. Password fields,
 * fields that are not general text (email, web address and similar),
 * [android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING] and
 * incognito mode take the same path.
 */
object TypingLogs {
    const val DATABASE_NAME = "typing_log.db"

    /** Test hook: when set, [get] and [forSettings] return this log. */
    @Volatile
    var instanceForTesting: TypingLog? = null

    @Volatile
    private var instance: TypingLog? = null

    /** The real log, for clearing and exporting even while recording is off. */
    @JvmStatic
    fun get(context: Context): TypingLog {
        instanceForTesting?.let { return it }
        instance?.let { return it }
        return synchronized(this) {
            instance ?: SqliteTypingLog(context.applicationContext).also { instance = it }
        }
    }

    /** The log for a key event in [settingsValues], or [NoOpTypingLog] if this field/switch must not be recorded. */
    @JvmStatic
    fun forSettings(context: Context, settingsValues: SettingsValues): TypingLog {
        if (!settingsValues.mTypingLogEnabled
            || settingsValues.mIncognitoModeEnabled
            || settingsValues.mInputAttributes.mNoLearning
            || settingsValues.mInputAttributes.mIsPasswordField
            || !settingsValues.mInputAttributes.mIsGeneralTextInput
        ) {
            return NoOpTypingLog
        }
        return get(context)
    }

    /** The fixed database path, also used by tests and `run-as`. */
    fun databaseFile(context: Context): File =
        File(context.applicationContext.noBackupFilesDir, DATABASE_NAME)

    /** Drops the process instance between tests. */
    fun resetForTesting() {
        instanceForTesting = null
        instance = null
    }
}
