// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.latin.utils

import android.os.Build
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
            val subtypes = SubtypeSettings.getEnabledSubtypesWithoutLockFallback()
            val imeId = richImm.inputMethodInfoOfThisIme.id
            val imm = richImm.inputMethodManager
            // Always pass the full list, so a removed language is removed from Android's list as well.
            imm.setAdditionalInputMethodSubtypes(imeId, subtypes.toTypedArray())
            imm.setExplicitlyEnabledInputMethodSubtypes(imeId, subtypes.map { it.hashCode() }.toIntArray())
        } catch (e: RuntimeException) {
            Log.w(TAG, "could not sync subtypes with Android", e)
        }
    }
}
