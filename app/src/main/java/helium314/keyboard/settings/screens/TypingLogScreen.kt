// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.typinglog.TypingLogs
import helium314.keyboard.settings.SearchSettingsScreen
import helium314.keyboard.settings.dialogs.ConfirmationDialog
import helium314.keyboard.settings.filePicker
import helium314.keyboard.settings.preferences.Preference
import helium314.keyboard.settings.preferences.SwitchPreference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The opt-in typing log: its switch, an export button and a clear button. */
@Composable
fun TypingLogScreen(onClickBack: () -> Unit) {
    val context = LocalContext.current
    val typingLog = remember(context) { TypingLogs.get(context) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val exportLauncher = filePicker { uri ->
        val output = try {
            context.contentResolver.openOutputStream(uri)
        } catch (error: Throwable) {
            null
        }
        if (output == null) {
            Toast.makeText(context, R.string.typing_log_export_failed, Toast.LENGTH_SHORT).show()
            return@filePicker
        }
        typingLog.export(output) {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(context, R.string.typing_log_export_done, Toast.LENGTH_SHORT).show()
            }
        }
    }

    SearchSettingsScreen(
        onClickBack = onClickBack,
        title = stringResource(R.string.typing_log_title),
        settings = emptyList()
    ) {
        SwitchPreference(
            name = stringResource(R.string.typing_log_title),
            description = stringResource(R.string.typing_log_switch_summary),
            key = Settings.PREF_TYPING_LOG_ENABLED,
            default = Defaults.PREF_TYPING_LOG_ENABLED
        )
        Preference(
            name = stringResource(R.string.typing_log_export),
            description = stringResource(R.string.typing_log_export_summary),
            onClick = { exportLauncher.launch(exportIntent(context)) }
        )
        Preference(
            name = stringResource(R.string.typing_log_clear),
            description = stringResource(R.string.typing_log_clear_summary),
            onClick = { confirmClear = true }
        )
    }

    if (confirmClear) {
        ConfirmationDialog(
            onDismissRequest = { confirmClear = false },
            onConfirmed = {
                confirmClear = false
                typingLog.clear()
                Toast.makeText(context, R.string.typing_log_cleared, Toast.LENGTH_SHORT).show()
            },
            content = { Text(stringResource(R.string.typing_log_clear_confirm_message)) },
            title = { Text(stringResource(R.string.typing_log_clear_confirm_title)) }
        )
    }
}

private fun exportIntent(context: Context): Intent {
    val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    return Intent(Intent.ACTION_CREATE_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType("application/octet-stream")
        .putExtra(Intent.EXTRA_TITLE, "typing_log_$date.db")
}
