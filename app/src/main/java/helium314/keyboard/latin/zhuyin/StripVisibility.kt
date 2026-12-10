// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import android.view.View
import helium314.keyboard.compat.isDeviceLocked
import helium314.keyboard.keyboard.KeyboardSwitcher.KeyboardSwitchState
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.Log
import java.util.WeakHashMap

/**
 * Logs each change of the suggestion strip's or the strip container's
 * visibility, with the call site and the state that explains it, so a logcat
 * read after the strip goes missing shows which path hid it.
 *
 * Debug builds only. A line is written only when the visibility actually
 * changes, and it holds no typed text, reading, candidate or other field
 * content: the field's package name is the only text from the field.
 */
object StripVisibility {
    const val TAG = "StripVisibility"

    // Views are recreated with the input view, so a weak map neither leaks them
    // nor lets an old view's state suppress a new view's first line.
    private val lastVisibility = WeakHashMap<View, Int>()

    @JvmStatic
    fun log(
        site: String,
        switchState: KeyboardSwitchState,
        container: View,
        strip: View,
        packageName: String?
    ) = log(site, switchState, container, strip, packageName, BuildConfig.DEBUG)

    /** [debugBuild] is separate so tests can check the release path in a debug build. */
    @JvmStatic
    internal fun log(
        site: String,
        switchState: KeyboardSwitchState,
        container: View,
        strip: View,
        packageName: String?,
        debugBuild: Boolean
    ) {
        if (!debugBuild) return
        val containerVisibility = container.visibility
        val stripVisibility = strip.visibility
        if (lastVisibility[container] == containerVisibility &&
            lastVisibility[strip] == stripVisibility
        ) {
            return
        }
        lastVisibility[container] = containerVisibility
        lastVisibility[strip] = stripVisibility

        val settings = Settings.getValues()
        Log.d(
            TAG,
            "$site: container=${visibilityName(containerVisibility)}" +
                " strip=${visibilityName(stripVisibility)}" +
                " keyboard=$switchState" +
                " toolbar=${settings?.mToolbarMode ?: "?"}" +
                " locked=${isDeviceLocked(strip.context)}" +
                " settingsLocked=${settings?.mIsLocked ?: "?"}" +
                " package=${packageName?.takeIf { it.isNotEmpty() } ?: "-"}"
        )
    }

    private fun visibilityName(visibility: Int) = when (visibility) {
        View.VISIBLE -> "visible"
        View.INVISIBLE -> "invisible"
        else -> "gone"
    }

    /** Forgets what was last logged, so tests start from a clean slate. */
    @JvmStatic
    internal fun reset() {
        lastVisibility.clear()
    }
}
