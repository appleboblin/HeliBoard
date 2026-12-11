// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.typinglog

import android.content.Context
import android.content.SharedPreferences
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValues
import helium314.keyboard.latin.utils.prefs
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertSame

@RunWith(RobolectricTestRunner::class)
class TypingLogPolicyTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val recording = RecordingTypingLog()

    @Before fun setUp() {
        TypingLogs.resetForTesting()
        TypingLogs.instanceForTesting = recording
        context.prefs().edit { clear() }
    }

    @After fun tearDown() {
        TypingLogs.resetForTesting()
        context.prefs().edit { clear() }
    }

    private fun settingsValues(
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        imeOptions: Int = 0,
        enabled: Boolean = true,
        alwaysIncognito: Boolean = false
    ): SettingsValues {
        val prefs: SharedPreferences = context.prefs()
        prefs.edit {
            putBoolean(Settings.PREF_TYPING_LOG_ENABLED, enabled)
            putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, alwaysIncognito)
        }
        val editorInfo = EditorInfo().apply {
            this.inputType = inputType
            this.imeOptions = imeOptions
        }
        return SettingsValues(
            context,
            prefs,
            context.resources,
            InputAttributes(editorInfo, false, context.packageName)
        )
    }

    @Test fun offIsNoOp() {
        assertSame(NoOpTypingLog, TypingLogs.forSettings(context, settingsValues(enabled = false)))
    }

    @Test fun passwordFieldIsNoOp() {
        assertSame(
            NoOpTypingLog,
            TypingLogs.forSettings(
                context,
                settingsValues(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
            )
        )
    }

    @Test fun emailFieldIsNoOp() {
        assertSame(
            NoOpTypingLog,
            TypingLogs.forSettings(
                context,
                settingsValues(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
            )
        )
    }

    @Test fun urlFieldIsNoOp() {
        assertSame(
            NoOpTypingLog,
            TypingLogs.forSettings(
                context,
                settingsValues(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
            )
        )
    }

    @Test fun noPersonalizedLearningIsNoOp() {
        assertSame(
            NoOpTypingLog,
            TypingLogs.forSettings(
                context,
                settingsValues(imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
            )
        )
    }

    @Test fun incognitoIsNoOp() {
        assertSame(NoOpTypingLog, TypingLogs.forSettings(context, settingsValues(alwaysIncognito = true)))
    }

    @Test fun ordinaryEnabledFieldUsesTheLog() {
        assertSame(recording, TypingLogs.forSettings(context, settingsValues()))
    }

    @Test fun defaultIsOff() {
        assertFalse(Defaults.PREF_TYPING_LOG_ENABLED)
    }
}
