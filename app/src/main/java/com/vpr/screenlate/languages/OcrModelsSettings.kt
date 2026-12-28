package com.vpr.screenlate.languages

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.R
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.displayName
import com.vpr.screenlate.ui.components.ConfirmDelete
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.InfoButton
import com.vpr.screenlate.ui.components.InfoDialog
import com.vpr.screenlate.ui.components.LabelWithInfo
import com.vpr.screenlate.ui.components.OfflineNoticeCard
import com.vpr.screenlate.ui.components.listSeparator
import com.vpr.screenlate.ui.components.ownDirection

/**
 * The on-device model of each turned-on language, under a subheading; a row opens the language's models, and so does
 * [openLanguage] (a language code) at first. Disabled rows stay visible while on-device recognition is off.
 */
@Composable
fun OcrModelRows(
    enabled: Boolean,
    openLanguage: String? = null,
    allowOpen: Boolean = enabled,
    viewModel: OcrModelsViewModel = hiltViewModel(),
) {
    val lists by viewModel.lists.collectAsStateWithLifecycle()
    val profiles by viewModel.profiles.collectAsStateWithLifecycle()
    val offlineMode by viewModel.offlineMode.collectAsStateWithLifecycle()
    val importState by viewModel.importState.collectAsStateWithLifecycle()
    var opened by rememberSaveable { mutableStateOf(openLanguage) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importFrom(uri)
    }
    LabelWithInfo(
        stringResource(R.string.ocr_models_heading),
        stringResource(R.string.ocr_models_info),
        style = MaterialTheme.typography.titleMedium,
    )
    lists.orEmpty().forEach { list ->
        val color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_ALPHA)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled) { opened = list.language.code }
                .padding(vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                profiles?.let { profiles ->
                    ChipFlag(
                        list.language,
                        profiles.flagCountry(list.language),
                        modifier = Modifier.alpha(if (enabled) 1f else DISABLED_ALPHA),
                    )
                }
                Text(list.language.displayName(), color = color)
            }
            Hint(list.active?.entry?.displayTitle() ?: stringResource(R.string.ocr_models_none))
        }
    }
    val shown = lists?.firstOrNull { it.language.code == opened }
    if ((enabled || allowOpen) && shown != null) {
        OcrModelDialog(
            shown,
            offlineMode = offlineMode,
            onChoose = { viewModel.choose(shown.language, it) },
            onDownload = viewModel::download,
            onDelete = viewModel::delete,
            onDismiss = {
                opened = null
                viewModel.dismissImport()
            },
        ) {
            // Files of a recognised kind often come with no type, so every file can be picked.
            ModelImportSection(importState, turnedOn = lists.orEmpty().map { it.language.code }) { picker.launch(arrayOf("*/*")) }
        }
    }
}

/** A language's models of the catalog, each to choose, download or delete. */
@Composable
private fun OcrModelDialog(
    list: LanguageModelList,
    offlineMode: Boolean,
    onChoose: (OcrModelOption) -> Unit,
    onDownload: (OcrModelOption) -> Unit,
    onDelete: (OcrModelOption) -> Unit,
    onDismiss: () -> Unit,
    importSection: @Composable () -> Unit,
) {
    var deleting by remember { mutableStateOf<OcrModelOption?>(null) }
    InfoDialog(stringResource(R.string.ocr_models_dialog_title, list.language.displayName()), onDismiss) {
        if (offlineMode && list.options.any { !it.installed && !it.bundled }) {
            OfflineNoticeCard(stringResource(R.string.ocr_models_offline_notice))
        }
        if (list.options.isEmpty()) Text(stringResource(R.string.ocr_models_empty))
        list.options.forEach { option ->
            OcrModelRow(
                list.language,
                option,
                offlineMode = offlineMode,
                onChoose = { onChoose(option) },
                onDownload = { onDownload(option) },
                onDelete = { deleting = option },
            )
        }
        if (list.options.isNotEmpty()) Hint(stringResource(R.string.ocr_models_dialog_hint))
        importSection()
        Hint(stringResource(R.string.ocr_models_third_party))
    }
    deleting?.let { option ->
        val context = LocalContext.current
        val title = option.entry.displayTitle()
        val text = buildList {
            add(stringResource(R.string.ocr_models_delete_text, title, Formatter.formatShortFileSize(context, option.bytes)))
            (option.deletion as? ModelDeletion.Allowed)?.alsoFor?.takeIf { it.isNotEmpty() }?.let { languages ->
                add(stringResource(R.string.ocr_models_delete_shared, languages.joinToString(listSeparator()) { it.displayName() }))
            }
        }.joinToString(" ")
        ConfirmDelete(
            title = stringResource(R.string.ocr_models_delete_title),
            text = text,
            onDelete = { onDelete(option) },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun OcrModelRow(
    language: Language,
    option: OcrModelOption,
    offlineMode: Boolean,
    onChoose: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val title = option.entry.displayTitle()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = option.active, enabled = option.installed, role = Role.RadioButton, onClick = onChoose),
    ) {
        RadioButton(selected = option.active, onClick = null, enabled = option.installed)
        Column(modifier = Modifier.weight(1f).padding(start = 8.dp, top = 4.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false))
                option.entry.description().takeIf { it.isNotEmpty() }?.let { InfoButton(title, ownDirection(it)) }
            }
            val details = buildList {
                if (option.recommended) add(stringResource(R.string.ocr_models_recommended))
                val size = Formatter.formatShortFileSize(context, option.bytes)
                add(if (option.installed) stringResource(R.string.ocr_models_installed_size, size) else size)
                if (option.bundled) add(stringResource(R.string.bundled_included))
            }
            Hint(details.joinToString(" · "))
            if (option.entry.misreadsBusyScreens) Hint(stringResource(R.string.ocr_models_busy_screens))
            val users = (option.deletion as? ModelDeletion.InUse)?.languages?.filter { it != language }.orEmpty()
            if (users.isNotEmpty()) Hint(stringResource(R.string.ocr_models_in_use, users.joinToString(listSeparator()) { it.displayName() }))
        }
        when {
            option.downloading -> Box(modifier = Modifier.padding(12.dp)) {
                val percent = option.percent ?: -1
                if (percent >= 0) {
                    CircularProgressIndicator(progress = { percent / 100f }, modifier = Modifier.size(24.dp))
                } else {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
            !option.installed -> TextButton(onClick = onDownload, enabled = !offlineMode || option.bundled) {
                Text(stringResource(if (option.bundled) R.string.bundled_install else R.string.dictionaries_download))
            }
            option.deletion is ModelDeletion.Allowed -> TextButton(onClick = onDelete) { Text(stringResource(R.string.action_delete)) }
        }
    }
}

/** Material's alpha of disabled content. */
private const val DISABLED_ALPHA = 0.38f
