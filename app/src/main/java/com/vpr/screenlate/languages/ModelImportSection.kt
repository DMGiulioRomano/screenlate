package com.vpr.screenlate.languages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vpr.screenlate.R
import com.vpr.screenlate.core.common.languageName
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.listSeparator

/** The button that installs a recognition model from a file ([onPick] opens the picker) and what became of the last one. */
@Composable
internal fun ModelImportSection(state: ModelImportState?, turnedOn: List<String>, onPick: () -> Unit) {
    val running = state != null && state.result == null
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = onPick, enabled = !running) { Text(stringResource(R.string.ocr_import_button)) }
        when (val result = state?.result) {
            null -> Hint(stringResource(if (running) R.string.ocr_import_running else R.string.ocr_import_hint))
            is ModelImport.Installed -> Text(installedText(result, turnedOn), color = MaterialTheme.colorScheme.primary)
            is ModelImport.Dictionary -> Refusal(stringResource(R.string.ocr_import_dictionary))
            is ModelImport.Altered -> Refusal(stringResource(R.string.ocr_import_altered, result.entry.displayTitle()), result.sha256)
            is ModelImport.Unknown -> Refusal(stringResource(R.string.ocr_import_unknown), result.sha256)
            is ModelImport.Failed -> Refusal(stringResource(R.string.ocr_import_failed, result.error.orEmpty()).trim())
        }
    }
}

@Composable
private fun installedText(result: ModelImport.Installed, turnedOn: List<String>): String {
    val title = result.entry.displayTitle()
    val separator = listSeparator()
    return when {
        result.languages.none { it in turnedOn } ->
            stringResource(R.string.ocr_import_done_unused, title, result.languages.joinToString(separator) { languageName(it) })
        result.missing.isNotEmpty() ->
            stringResource(R.string.ocr_import_done_missing, title, result.missing.joinToString(separator) { it.displayTitle() })
        else -> stringResource(R.string.ocr_import_done, title)
    }
}

/** Why the file was not installed, with the checksum that was compared, for a look at where the file came from. */
@Composable
private fun Refusal(text: String, sha256: String? = null) {
    Text(text, color = MaterialTheme.colorScheme.error)
    if (sha256 != null) {
        Hint(stringResource(R.string.ocr_import_hint))
        Hint(stringResource(R.string.ocr_import_checksum, sha256))
    }
}
