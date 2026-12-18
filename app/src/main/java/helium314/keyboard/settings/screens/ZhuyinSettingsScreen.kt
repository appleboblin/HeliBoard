// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import helium314.keyboard.latin.R
import helium314.keyboard.latin.dictionary.history.AutoCorrectUndoHistory
import helium314.keyboard.latin.utils.IntentUtils
import helium314.keyboard.latin.utils.NextScreenIcon
import helium314.keyboard.latin.utils.ZhuyinMigration
import helium314.keyboard.latin.zhuyin.ZhuyinSettingsActions
import helium314.keyboard.settings.ActionRow
import helium314.keyboard.settings.SearchScreen
import helium314.keyboard.settings.SettingsDestination
import helium314.keyboard.settings.dialogs.ConfirmationDialog
import helium314.keyboard.settings.dialogs.InfoDialog
import helium314.keyboard.settings.dialogs.ThreeButtonAlertDialog
import helium314.keyboard.settings.filePicker
import helium314.keyboard.settings.preferences.Preference
import io.github.appleboblin.zhuyin.UserDictionaryEntry
import io.github.appleboblin.zhuyin.UserDictionaryImportPolicy
import io.github.appleboblin.zhuyin.android.SqliteUserDictionaryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStreamWriter

/** A row in the word list: a word, or the note that the search was cut short. */
private sealed interface ZhuyinListItem {
    data class Word(val entry: UserDictionaryEntry) : ZhuyinListItem
    data class LimitNote(val shown: Int) : ZhuyinListItem
}

/**
 * The Zhuyin word list: search, add, delete, import, export and clear learning.
 *
 * It reads and writes the same store the keyboard uses, so a change made here
 * is offered by the keyboard on the next field. The list and its search come
 * from the store, which narrows by reading or word and keeps the newest first.
 * A search that reaches the store's limit says how many matches it shows.
 */
@Composable
fun ZhuyinSettingsScreen(onClickBack: () -> Unit) {
    val context = LocalContext.current
    val actions = rememberZhuyinSettingsActions()
    val scope = rememberCoroutineScope()
    // Reading this in filteredItems re-runs the query after an edit.
    var listVersion by remember { mutableIntStateOf(0) }
    var showAddWord by remember { mutableStateOf(false) }
    var entryToDelete by remember { mutableStateOf<UserDictionaryEntry?>(null) }
    var confirmClearLearning by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun report(error: Throwable, stringId: Int) {
        message = context.getString(
            stringId,
            error.message ?: context.getString(R.string.zhuyin_settings_unknown_error)
        )
    }

    val importPicker = filePicker { uri ->
        scope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { actions.import(it) }
                        ?: throw IllegalStateException()
                }
                listVersion++
                message = context.getString(
                    R.string.zhuyin_settings_import_result,
                    outcome.added,
                    outcome.skipped
                )
            } catch (error: Exception) {
                report(error, R.string.zhuyin_settings_import_failed)
            }
        }
    }
    val exportPicker = filePicker { uri ->
        scope.launch {
            try {
                val count = withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        OutputStreamWriter(output, Charsets.UTF_8).use { actions.export(it) }
                    } ?: throw IllegalStateException()
                }
                message = context.resources.getQuantityString(
                    R.plurals.zhuyin_settings_export_result,
                    count,
                    count
                )
            } catch (error: Exception) {
                report(error, R.string.zhuyin_settings_export_failed)
            }
        }
    }

    SearchScreen(
        onClickBack = onClickBack,
        title = { Text(stringResource(R.string.zhuyin_settings_title)) },
        filteredItems = { term ->
            if (listVersion < 0) {
                emptyList()
            } else {
                val result = actions.search(term)
                buildList {
                    if (result.limitReached) {
                        add(ZhuyinListItem.LimitNote(result.entries.size))
                    }
                    result.entries.forEach { add(ZhuyinListItem.Word(it)) }
                }
            }
        },
        itemContent = { item ->
            when (item) {
                is ZhuyinListItem.LimitNote -> Text(
                    stringResource(R.string.zhuyin_settings_search_limit, item.shown),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
                is ZhuyinListItem.Word -> {
                    val entry = item.entry
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.word, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                entry.zhuyin,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { entryToDelete = entry }) {
                            Icon(
                                painterResource(R.drawable.ic_bin),
                                stringResource(R.string.zhuyin_settings_delete_word)
                            )
                        }
                    }
                }
            }
        },
        menu = listOf(
            stringResource(R.string.zhuyin_settings_import) to {
                importPicker.launch(
                    IntentUtils.getResolvableTypeIntent(context, "*/*")
                        .setAction(Intent.ACTION_OPEN_DOCUMENT)
                        .putExtra(
                            Intent.EXTRA_MIME_TYPES,
                            arrayOf("application/json", "text/plain")
                        )
                )
            },
            stringResource(R.string.zhuyin_settings_export) to {
                exportPicker.launch(
                    IntentUtils.getResolvableTypeIntent(context, "application/json")
                        .setAction(Intent.ACTION_CREATE_DOCUMENT)
                        .putExtra(Intent.EXTRA_TITLE, "zhuyin_words.json")
                )
            },
            stringResource(R.string.zhuyin_settings_clear_learning) to {
                confirmClearLearning = true
            }
        )
    )
    ExtendedFloatingActionButton(
        onClick = { showAddWord = true },
        text = { Text(stringResource(R.string.zhuyin_settings_add_word)) },
        icon = {
            Icon(
                painterResource(R.drawable.ic_plus),
                stringResource(R.string.zhuyin_settings_add_word)
            )
        },
        modifier = Modifier.wrapContentSize(Alignment.BottomEnd).padding(all = 12.dp)
            .then(Modifier.safeDrawingPadding())
    )

    if (showAddWord) {
        AddWordDialog(
            onDismissRequest = { showAddWord = false },
            onAdd = { reading, word ->
                try {
                    actions.add(reading, word)
                    listVersion++
                } catch (error: Exception) {
                    message = error.message
                        ?: context.getString(R.string.zhuyin_settings_unknown_error)
                }
            }
        )
    }
    entryToDelete?.let { entry ->
        ConfirmationDialog(
            onDismissRequest = { entryToDelete = null },
            onConfirmed = {
                try {
                    if (actions.delete(entry)) listVersion++
                } catch (error: Exception) {
                    message = error.message
                        ?: context.getString(R.string.zhuyin_settings_unknown_error)
                }
            },
            title = { Text(stringResource(R.string.zhuyin_settings_delete_title, entry.word)) },
            content = { Text(entry.zhuyin) },
            confirmButtonText = stringResource(R.string.delete)
        )
    }
    if (confirmClearLearning) {
        ConfirmationDialog(
            onDismissRequest = { confirmClearLearning = false },
            onConfirmed = {
                try {
                    actions.clearLearning()
                    AutoCorrectUndoHistory.clear(context)
                    message = context.getString(R.string.zhuyin_settings_learning_cleared)
                } catch (error: Exception) {
                    message = error.message
                        ?: context.getString(R.string.zhuyin_settings_unknown_error)
                }
            },
            title = { Text(stringResource(R.string.zhuyin_settings_clear_learning_title)) },
            content = { Text(stringResource(R.string.zhuyin_settings_clear_learning_message)) },
            confirmButtonText = stringResource(R.string.zhuyin_settings_clear)
        )
    }
    message?.let {
        InfoDialog(it) { message = null }
    }
}

@Composable
private fun AddWordDialog(
    onDismissRequest: () -> Unit,
    onAdd: (reading: String, word: String) -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    var reading by remember { mutableStateOf("") }
    var word by remember { mutableStateOf("") }
    val valid = remember(reading, word) {
        runCatching { UserDictionaryImportPolicy.validatedEntry(reading, word) }.isSuccess
    }
    ThreeButtonAlertDialog(
        onDismissRequest = onDismissRequest,
        onConfirmed = { onAdd(reading, word) },
        checkOk = { valid },
        confirmButtonText = stringResource(R.string.save),
        title = { Text(stringResource(R.string.zhuyin_settings_add_word)) },
        content = {
            LaunchedEffect(Unit) { focusRequester.requestFocus() }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextField(
                    value = reading,
                    onValueChange = { reading = it },
                    label = { Text(stringResource(R.string.zhuyin_settings_reading)) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    singleLine = true
                )
                TextField(
                    value = word,
                    onValueChange = { word = it },
                    label = { Text(stringResource(R.string.zhuyin_settings_word)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardActions = KeyboardActions {
                        if (valid) {
                            onAdd(reading, word)
                            onDismissRequest()
                        }
                    }
                )
                if (!valid && reading.isNotBlank() && word.isNotBlank()) {
                    Text(
                        stringResource(R.string.zhuyin_settings_invalid_entry),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    )
}

@Composable
private fun rememberZhuyinSettingsActions(): ZhuyinSettingsActions {
    val context = LocalContext.current
    val store = remember(context) {
        // The keyboard's engine does the same rename before it opens the store,
        // so the screen sees a word list from before the Bopomofo rename too.
        ZhuyinMigration.migrateDatabase(context)
        SqliteUserDictionaryStore(context, ZhuyinMigration.NEW_DATABASE)
    }
    DisposableEffect(store) {
        onDispose { store.close() }
    }
    return remember(store) { ZhuyinSettingsActions(store) }
}

/** The main settings entry to the Zhuyin word list. */
@Composable
fun ZhuyinSettingsPreference() {
    Preference(
        name = stringResource(R.string.zhuyin_settings_title),
        onClick = { SettingsDestination.navigateTo(SettingsDestination.ZhuyinSettings) },
        icon = R.drawable.ic_dictionary
    ) { NextScreenIcon() }
}

/** The Zhuyin subtype page's entry to the Zhuyin word list. */
@Composable
fun ZhuyinSettingsRow() {
    ActionRow(onClick = { SettingsDestination.navigateTo(SettingsDestination.ZhuyinSettings) }) {
        Text(
            stringResource(R.string.zhuyin_settings_title),
            modifier = Modifier.weight(1f).padding(start = 10.dp)
        )
        NextScreenIcon()
    }
}
