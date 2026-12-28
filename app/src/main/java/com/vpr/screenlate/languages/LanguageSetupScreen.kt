package com.vpr.screenlate.languages

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.R
import com.vpr.screenlate.core.common.displayName
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.common.languageName
import com.vpr.screenlate.dictionaries.rememberImportNotificationsAsk
import com.vpr.screenlate.dictionary.api.catalog.CatalogCategory
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.ui.components.BackButton
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.ownDirection
import com.vpr.screenlate.ui.theme.AccentDefaults

@get:StringRes
val CatalogCategory.label: Int
    get() = when (this) {
        CatalogCategory.MAIN -> R.string.catalog_category_main
        CatalogCategory.FORMS -> R.string.catalog_category_forms
        CatalogCategory.FREQUENCY -> R.string.catalog_category_frequency
        CatalogCategory.PRONUNCIATION -> R.string.catalog_category_pronunciation
        CatalogCategory.GLOSSARY -> R.string.catalog_category_glossary
        CatalogCategory.CHARACTERS -> R.string.catalog_category_characters
        CatalogCategory.OCR_MODEL -> R.string.catalog_category_ocr_model
    }

/**
 * What a language being turned on still needs: the files the app carries or has already, a card per category, and the
 * ones the user has to import ([LanguageSetupState.missing], [LanguageSetupState.modelsToImport]). [onDone] runs once the
 * language is on and the installs are queued.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageSetupScreen(onBack: () -> Unit, onDone: () -> Unit, viewModel: LanguageSetupViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val flagCountry by viewModel.flagCountry.collectAsStateWithLifecycle()
    val confirmation by viewModel.confirmed.collectAsStateWithLifecycle()
    // The screen closes once the installs are queued and the notification question, if asked, is answered. A
    // recreated screen has lost the question's explanation dialog, so it does not wait for it.
    var asking by remember { mutableStateOf(false) }
    val askNotifications = rememberImportNotificationsAsk(onAnswered = { asking = false })
    val confirm = {
        if (state.installs.isNotEmpty()) asking = askNotifications()
        viewModel.confirm()
    }
    // The permission's answer arrives before the screen is resumed, and navigation waits for that.
    if (confirmation == LanguageSetupViewModel.Confirmation.QUEUED && !asking) {
        LifecycleResumeEffect(Unit) {
            onDone()
            onPauseOrDispose {}
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ChipFlag(state.language, flagCountry, sizeDp = 24)
                        Text(state.language.displayName(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { BackButton(onBack) },
            )
        },
        bottomBar = {
            ConfirmBar(
                state = state,
                enabled = state.canConfirm && confirmation == LanguageSetupViewModel.Confirmation.NONE,
                onConfirm = confirm,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.language_setup_import, state.language.displayName()))
            state.categories.forEach { category ->
                CategoryCard(state, category, onTick = viewModel::tick, onMain = viewModel::setMain)
            }
            if (state.needsForms) Hint(stringResource(R.string.language_setup_import_forms, "wty-${state.language.dictionaryCode}-en"))
            if (state.modelsToImport.isNotEmpty()) ModelsToImportCard(state.modelsToImport)
            if (state.categories.any { it.items.isNotEmpty() }) Hint(stringResource(R.string.language_setup_third_party))
        }
    }
}

@Composable
private fun CategoryCard(
    state: LanguageSetupState,
    category: SetupCategory,
    onTick: (SetupItem, Boolean) -> Unit,
    onMain: (String, Boolean) -> Unit,
) {
    val title = stringResource(category.category.label)
    val sample = state.language.support.pronunciationSample
    SectionCard(
        title = title,
        info = when {
            category.category == CatalogCategory.PRONUNCIATION && sample != null ->
                stringResource(R.string.language_setup_pronunciation_info, sample)
            category.category == CatalogCategory.OCR_MODEL && state.mainCandidates.isNotEmpty() ->
                stringResource(R.string.language_setup_models_choice)
            else -> null
        },
    ) {
        category.items.forEachIndexed { index, item ->
            if (index > 0) HorizontalDivider()
            val model = item.entry.model?.takeIf { it in state.mainCandidates }
            SetupItemRow(
                item,
                ticked = category.ticked(item, state.choices),
                radio = category.fixed && !item.fallback,
                onTick = { onTick(item, it) },
                main = model?.let { it == state.mainModel },
                onMain = { main -> model?.let { onMain(it, main) } },
                busyScreens = item.entry.misreadsBusyScreens,
            )
        }
        when {
            category.items.isEmpty() -> Text(
                stringResource(R.string.language_setup_import_category),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
            category.category in state.missing -> Text(
                stringResource(R.string.language_setup_choose_one),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** The model files of which one, with the detector its title names, lets the language be read off the screen. */
@Composable
private fun ModelsToImportCard(models: List<CatalogEntry>) {
    SectionCard(title = stringResource(CatalogCategory.OCR_MODEL.label)) {
        Text(stringResource(R.string.language_setup_import_models), style = MaterialTheme.typography.bodyMedium)
        models.forEach { Hint("• ${it.displayTitle()} (${it.fileName})") }
    }
}

/**
 * [main] is set on a ticked on-device model: whether it is the language's main model, with a switch for it.
 * [busyScreens] says that the model misreads the language on busy screens.
 */
@Composable
private fun SetupItemRow(
    item: SetupItem,
    ticked: Boolean,
    radio: Boolean,
    onTick: (Boolean) -> Unit,
    main: Boolean? = null,
    onMain: (Boolean) -> Unit = {},
    busyScreens: Boolean = false,
) {
    val entry = item.entry
    val changeable = !item.installed && !radio
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = ticked, enabled = changeable, role = if (radio) Role.RadioButton else Role.Checkbox, onValueChange = onTick),
    ) {
        if (radio) {
            RadioButton(selected = true, onClick = null, modifier = Modifier.padding(12.dp))
        } else {
            Checkbox(checked = ticked, onCheckedChange = null, enabled = changeable, modifier = Modifier.padding(12.dp))
        }
        Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(entry.displayTitle(), style = MaterialTheme.typography.bodyLarge)
            if (item.fallback) {
                Text(stringResource(R.string.language_setup_fallback, languageName(entry.sourceLanguage)), style = MaterialTheme.typography.bodySmall)
            }
            if (busyScreens) Text(stringResource(R.string.ocr_models_busy_screens), style = MaterialTheme.typography.bodySmall)
            val size = if (item.installed) {
                stringResource(R.string.dictionaries_installed_mark)
            } else {
                Formatter.formatShortFileSize(LocalContext.current, item.fileBytes)
            }
            Text(
                listOf(size, entry.license).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = if (item.installed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            entry.description().takeIf { it.isNotEmpty() }?.let { Text(ownDirection(it), style = MaterialTheme.typography.bodySmall) }
            if (main != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.language_setup_main_model), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = main, onCheckedChange = onMain, colors = AccentDefaults.switchColors())
                }
            }
        }
    }
}

/** The confirm button with the space the installs take, or why it is disabled. */
@Composable
private fun ConfirmBar(state: LanguageSetupState, enabled: Boolean, onConfirm: () -> Unit) {
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    Surface(tonalElevation = 3.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Button(onClick = onConfirm, enabled = enabled, modifier = Modifier.fillMaxWidth(), colors = AccentDefaults.buttonColors()) {
                Text(stringResource(R.string.language_setup_turn_on), textAlign = TextAlign.Center)
            }
            when {
                !state.enoughSpace -> Text(
                    stringResource(R.string.language_setup_no_space, size(state.totals.neededBytes), size(state.freeBytes)),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                state.installs.isNotEmpty() -> Hint(stringResource(R.string.language_setup_after_import, size(state.totals.installedBytes)))
            }
        }
    }
}
