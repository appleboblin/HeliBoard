// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import android.view.View
import helium314.keyboard.compat.isDeviceLocked
import helium314.keyboard.keyboard.KeyboardSwitcher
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

    /**
     * Test hook: overrides [BuildConfig.DEBUG], which is false in the CI's
     * runTests build, so the tests can exercise the debug lines there.
     */
    @Volatile
    internal var debugBuildForTesting: Boolean? = null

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
    ) {
        if (!(debugBuildForTesting ?: BuildConfig.DEBUG)) return
        val containerVisibility = container.visibility
        val stripVisibility = strip.visibility
        if (!isNew(container, containerVisibility) && !isNew(strip, stripVisibility)) {
            return
        }
        remember(container, containerVisibility)
        remember(strip, stripVisibility)

        Log.d(
            TAG,
            line(
                site,
                "container=${visibilityName(containerVisibility)}" +
                    " strip=${visibilityName(stripVisibility)}",
                switchState,
                strip,
                packageName
            )
        )
    }

    /**
     * Logs a change made from inside the strip itself, where the call site has
     * no strip container at hand: the toolbar toggle hides the inner
     * suggestions view, and the inline-suggestion workaround copies the
     * strip's own visibility onto it. The line records both views and whether
     * the toolbar is showing, so a stuck-open toolbar can be told apart from a
     * hidden strip.
     */
    @JvmStatic
    fun logFromStrip(
        site: String,
        strip: View,
        suggestions: View,
        toolbarShowing: Boolean
    ) {
        if (!(debugBuildForTesting ?: BuildConfig.DEBUG)) return
        // The strip sits directly in the strip container in strip_container.xml.
        val container = strip.parent as? View
        val containerVisibility = container?.visibility
        val stripVisibility = strip.visibility
        val suggestionsVisibility = suggestions.visibility
        if (!isNew(container, containerVisibility) &&
            !isNew(strip, stripVisibility) &&
            !isNew(suggestions, suggestionsVisibility)
        ) {
            return
        }
        remember(container, containerVisibility)
        remember(strip, stripVisibility)
        remember(suggestions, suggestionsVisibility)

        val switcher = KeyboardSwitcher.getInstance()
        Log.d(
            TAG,
            line(
                site,
                "container=${containerVisibility?.let(::visibilityName) ?: "-"}" +
                    " strip=${visibilityName(stripVisibility)}" +
                    " suggestions=${visibilityName(suggestionsVisibility)}" +
                    " toolbarShowing=$toolbarShowing",
                switcher.keyboardSwitchState,
                strip,
                switcher.keyboard?.mId?.editorInfo?.packageName
            )
        )
    }

    private fun isNew(view: View?, visibility: Int?) =
        view != null && lastVisibility[view] != visibility

    private fun remember(view: View?, visibility: Int?) {
        if (view != null && visibility != null) lastVisibility[view] = visibility
    }

    private fun line(
        site: String,
        visibilityFields: String,
        switchState: KeyboardSwitchState,
        contextView: View,
        packageName: String?
    ): String {
        val settings = Settings.getValues()
        return "$site: $visibilityFields" +
            " keyboard=$switchState" +
            " toolbar=${settings?.mToolbarMode ?: "?"}" +
            " locked=${isDeviceLocked(contextView.context)}" +
            " settingsLocked=${settings?.mIsLocked ?: "?"}" +
            " package=${packageName?.takeIf { it.isNotEmpty() } ?: "-"}"
    }

    private fun visibilityName(visibility: Int) = when (visibility) {
        View.VISIBLE -> "visible"
        View.INVISIBLE -> "invisible"
        else -> "gone"
    }

    /** Forgets what was last logged and the test override, so tests start clean. */
    @JvmStatic
    internal fun reset() {
        debugBuildForTesting = null
        lastVisibility.clear()
    }
}
