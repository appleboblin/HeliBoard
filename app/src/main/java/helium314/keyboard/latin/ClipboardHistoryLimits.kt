// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.SharedPreferences
import androidx.core.content.edit
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings

/**
 * The choices for how long unpinned clipboard clips are kept and how many are kept.
 * Retention is stored in minutes; [RETENTION_FOREVER] and [COUNT_NO_LIMIT] mean no limit.
 */
object ClipboardHistoryLimits {
    const val TEN_MINUTES = 10
    const val ONE_HOUR = 60
    const val ONE_DAY = 24 * ONE_HOUR
    const val ONE_WEEK = 7 * ONE_DAY
    const val THIRTY_DAYS = 30 * ONE_DAY
    const val RETENTION_FOREVER = 0
    val RETENTION_CHOICES = listOf(TEN_MINUTES, ONE_HOUR, ONE_DAY, ONE_WEEK, THIRTY_DAYS, RETENTION_FOREVER)

    const val COUNT_10 = 10
    const val COUNT_25 = 25
    const val COUNT_50 = 50
    const val COUNT_100 = 100
    const val COUNT_NO_LIMIT = 0
    val COUNT_CHOICES = listOf(COUNT_10, COUNT_25, COUNT_50, COUNT_100, COUNT_NO_LIMIT)

    /**
     * Maps the old minute slider's value to the new choice: the shortest finite choice at or
     * above the old value, or forever for 121 and above. Values that already are new choices
     * are left alone, so this is safe to run more than once.
     */
    fun normalizeRetentionTime(minutes: Int): Int {
        if (minutes in RETENTION_CHOICES) return minutes
        if (minutes <= 0 || minutes >= 121) return RETENTION_FOREVER
        return RETENTION_CHOICES.first { it != RETENTION_FOREVER && it >= minutes }
    }

    fun migrateRetentionTime(prefs: SharedPreferences) {
        val key = Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME
        if (!prefs.contains(key)) return
        val current = prefs.getInt(key, Defaults.PREF_CLIPBOARD_HISTORY_RETENTION_TIME)
        val migrated = normalizeRetentionTime(current)
        if (migrated == current) return
        val countKey = Settings.PREF_CLIPBOARD_HISTORY_COUNT_LIMIT
        // The old no-limit value was 121 (or above); the new one is 0. Only the old value means
        // an existing install that chose to keep clips forever, so it also gets no count limit.
        val oldForever = migrated == RETENTION_FOREVER && current != RETENTION_FOREVER
        prefs.edit {
            putInt(key, migrated)
            if (oldForever && !prefs.contains(countKey)) putInt(countKey, COUNT_NO_LIMIT)
        }
    }
}
