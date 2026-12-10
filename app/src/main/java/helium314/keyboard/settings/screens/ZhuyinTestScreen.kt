// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PlatformImeOptions
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import helium314.keyboard.latin.R
import helium314.keyboard.latin.zhuyin.ZhuyinCompositionState
import helium314.keyboard.latin.zhuyin.ZhuyinTestActions
import helium314.keyboard.latin.utils.BackButton

/**
 * Debug-only field for the Zhuyin checks.
 *
 * The editable field is hidden like the gesture data test field, and the text
 * it receives is shown above it, so the committed and composing text can be
 * read while the keyboard covers the bottom of the screen. The private IME
 * option marks the field for future Zhuyin test instrumentation.
 */
const val zhuyinTestImeOption = "zhuyinTestField"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZhuyinTestScreen(onClickBack: () -> Unit) {
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue())
    }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    var composition by remember { mutableStateOf(ZhuyinCompositionState.composition) }
    DisposableEffect(Unit) {
        val listener = { composition = ZhuyinCompositionState.composition }
        ZhuyinCompositionState.addListener(listener)
        onDispose { ZhuyinCompositionState.removeListener(listener) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.zhuyin_test_field_title)) },
                navigationIcon = { BackButton(onClickBack) }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                text = stringResource(R.string.zhuyin_test_field_description),
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = value.text.ifEmpty { stringResource(R.string.zhuyin_test_field_empty) },
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.zhuyin_test_field_composition, composition),
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.zhuyin_test_field_cursor, value.selection.start, value.selection.end),
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = {
                value = TextFieldValue()
                ZhuyinTestActions.clearComposition?.run()
                focusRequester.requestFocus()
            }) {
                Text(stringResource(R.string.zhuyin_test_field_clear))
            }
            // Kept out of sight, as in the gesture data test field, but focusable.
            BasicTextField(
                value = value,
                onValueChange = { value = it },
                keyboardOptions = KeyboardOptions(
                    platformImeOptions = PlatformImeOptions(privateImeOptions = zhuyinTestImeOption),
                    imeAction = ImeAction.Default
                ),
                modifier = Modifier
                    .size(1.dp)
                    .alpha(0f)
                    .focusRequester(focusRequester)
            )
        }
    }
}
