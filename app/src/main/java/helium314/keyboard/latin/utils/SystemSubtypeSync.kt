// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.latin.utils

import android.inputmethodservice.InputMethodService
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
     * Tells Android the subtype HeliBoard is on when Android has a different one for it, such as
     * the dummy subtype from method_dummy.xml that a reinstall or update resets it to. Call it from
     * the IME's onStartInput: only the current input method gets that callback, and by then the
     * token [InputMethodService.switchInputMethod] needs is attached. [sync] must have run first, or
     * Android doesn't know the subtype yet.
     *
     * An equal subtype ID means Android is already on HeliBoard's subtype, so nothing is sent. If
     * it isn't, the switch calls back into LatinIME.onCurrentInputMethodSubtypeChanged, which
     * returns early for the subtype it already has, so this can't loop.
     */
    fun alignCurrentSubtype(service: InputMethodService) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        if (!RichInputMethodManager.isInitialized()) return
        try {
            val richImm = RichInputMethodManager.getInstance()
            val ownSubtype = richImm.currentSubtype.rawSubtype
            // The lock screen fallback only exists for HeliBoard's own switching, so Android
            // doesn't know it and must not be told about it.
            if (ownSubtype !in SubtypeSettings.getEnabledSubtypesWithoutLockFallback()) return
            val subtypeForAndroid = forAndroid(ownSubtype)
            val androidSubtype = richImm.inputMethodManager.currentInputMethodSubtype
            if (androidSubtype?.hashCode() == subtypeForAndroid.hashCode()) return
            service.switchInputMethod(richImm.inputMethodInfoOfThisIme.id, subtypeForAndroid)
        } catch (e: RuntimeException) {
            Log.w(TAG, "could not tell Android the current subtype", e)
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
     * The subtype as Android should list it. Zhuyin gets its space-bar name (繁體注音) in Android's
     * keyboard picker, while HeliBoard's settings keep the longer English name. The copy keeps the
     * subtype ID, so Android's InputMethodSubtype.equals still matches HeliBoard's own subtype.
     * It copies only the fields HeliBoard sets today: a field added to the subtypes later (layout
     * label, physical keyboard hint) has to be added here too.
     */
    @Suppress("DEPRECATION") // InputMethodSubtype.locale, still the only way to copy the locale string
    internal fun forAndroid(subtype: InputMethodSubtype): InputMethodSubtype {
        if (subtype.mainLayoutName() != "zhuyin") return subtype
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
