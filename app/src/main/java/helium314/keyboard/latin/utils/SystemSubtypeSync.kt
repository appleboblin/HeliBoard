// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.latin.utils

import android.os.Build
import android.view.inputmethod.InputMethodSubtype
import android.view.inputmethod.InputMethodSubtype.InputMethodSubtypeBuilder
import helium314.keyboard.latin.RichInputMethodManager

/**
 * Keeps Android's list of HeliBoard's languages in sync with HeliBoard's own settings.
 *
 * HeliBoard declares only a dummy subtype in method_dummy.xml and manages languages itself, so
 * Android doesn't show its language switcher for the keyboard. Registering the enabled subtypes at
 * runtime makes Android offer them in its switcher button and in system settings.
 */
object SystemSubtypeSync {
    private val TAG = SystemSubtypeSync::class.simpleName

    /** Does nothing below Android 14: setExplicitlyEnabledInputMethodSubtypes is Android 14+, and
     *  without it Android doesn't enable subtypes registered with setAdditionalInputMethodSubtypes. */
    @Suppress("DEPRECATION") // the only API that adds subtypes at runtime, and the one checked on Android 17
    fun sync() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        if (!RichInputMethodManager.isInitialized()) return
        try {
            val richImm = RichInputMethodManager.getInstance()
            val subtypes = SubtypeSettings.getEnabledSubtypesWithoutLockFallback().map { forAndroid(it) }
            val imeId = richImm.inputMethodInfoOfThisIme.id
            val imm = richImm.inputMethodManager
            // Always pass the full list, so a removed language is removed from Android's list as well.
            imm.setAdditionalInputMethodSubtypes(imeId, subtypes.toTypedArray())
            imm.setExplicitlyEnabledInputMethodSubtypes(imeId, subtypes.map { it.hashCode() }.toIntArray())
        } catch (e: RuntimeException) {
            Log.w(TAG, "could not sync subtypes with Android", e)
        }
    }

    /**
     * HeliBoard's own subtype for one that Android hands back (its switcher callback), so HeliBoard
     * never keeps the renamed copy from [forAndroid]. That copy has no name resource, and HeliBoard's
     * display-name cache would otherwise store a fallback name under the shared subtype ID.
     */
    fun fromAndroid(subtype: InputMethodSubtype): InputMethodSubtype =
        SubtypeSettings.getEnabledSubtypesWithoutLockFallback().firstOrNull { it == subtype } ?: subtype

    /**
     * The subtype as Android should list it. Bopomofo gets its space-bar name (繁體注音) in Android's
     * keyboard picker, while HeliBoard's settings keep the longer English name. The copy keeps the
     * subtype ID, so Android's InputMethodSubtype.equals still matches HeliBoard's own subtype.
     * It copies only the fields HeliBoard sets today: a field added to the subtypes later (layout
     * label, physical keyboard hint) has to be added here too.
     */
    @Suppress("DEPRECATION") // InputMethodSubtype.locale, still the only way to copy the locale string
    internal fun forAndroid(subtype: InputMethodSubtype): InputMethodSubtype {
        if (subtype.mainLayoutName() != "bopomofo") return subtype
        return InputMethodSubtypeBuilder()
            .setSubtypeId(subtype.hashCode()) // hashCode() is the subtype ID when one is set
            .setSubtypeNameResId(0) // Android uses the name override only without a name resource
            .setSubtypeNameOverride(SubtypeLocaleUtils.getSubtypeLanguageDisplayName(subtype.locale()))
            .setSubtypeIconResId(subtype.iconResId)
            .setSubtypeLocale(subtype.locale)
            .setLanguageTag(subtype.languageTag)
            .setSubtypeMode(subtype.mode)
            .setSubtypeExtraValue(subtype.extraValue)
            .setIsAsciiCapable(subtype.isAsciiCapable)
            .setIsAuxiliary(subtype.isAuxiliary)
            .setOverridesImplicitlyEnabledSubtype(subtype.overridesImplicitlyEnabledSubtype())
            .build()
    }
}
