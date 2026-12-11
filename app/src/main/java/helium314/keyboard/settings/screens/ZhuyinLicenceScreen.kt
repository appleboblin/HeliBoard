// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.Links
import helium314.keyboard.latin.utils.BackButton
import helium314.keyboard.latin.utils.NextScreenIcon
import helium314.keyboard.settings.preferences.Preference

/**
 * Lists the upstream licence next to the Zhuyin notices and data licences.
 * Each Zhuyin entry opens its verbatim text and the project links it came from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZhuyinLicencesScreen(onClickBack: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val entry = ZhuyinLicences.entries.firstOrNull { it.id == selected }
    val context = LocalContext.current

    BackHandler(enabled = entry != null) { selected = null }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(entry?.title ?: R.string.license)) },
                navigationIcon = {
                    BackButton {
                        if (entry != null) selected = null
                        else onClickBack()
                    }
                }
            )
        }
    ) { padding ->
        if (entry == null) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
            ) {
                Preference(
                    name = stringResource(R.string.english_ime_name),
                    description = stringResource(R.string.gnu_gpl),
                    onClick = { openLink(context, Links.LICENSE) },
                    icon = R.mipmap.ic_launcher_round,
                )
                ZhuyinLicences.entries.forEach { licence ->
                    Preference(
                        name = stringResource(licence.title),
                        description = stringResource(licence.licence),
                        onClick = { selected = licence.id },
                    ) { NextScreenIcon() }
                }
            }
        } else {
            LicenceDetail(entry, Modifier.padding(padding))
        }
    }
}

@Composable
private fun LicenceDetail(entry: ZhuyinLicence, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val text = remember(entry) {
        // Join the files' hard-wrapped lines for the screen only; the assets stay verbatim.
        reflowLicenceText(
            entry.assets.joinToString("\n\n") { asset ->
                context.assets.open(asset.assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
        )
    }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = stringResource(entry.licence),
            style = MaterialTheme.typography.titleMedium,
        )
        entry.links.forEach { link ->
            TextButton(onClick = { openLink(context, link.url) }) {
                Text(stringResource(link.label))
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SelectionContainer {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun openLink(context: Context, url: String) {
    context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
}
