package com.vpr.screenlate.settings

import android.content.ActivityNotFoundException
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.R
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.overlay.translate.TranslationTarget
import com.vpr.screenlate.overlay.translate.TranslatorApp
import com.vpr.screenlate.overlay.translate.TranslatorStatus
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.Segments
import com.vpr.screenlate.ui.components.SettingsScaffold
import com.vpr.screenlate.ui.components.SwitchRow

/** Whether Chinese sentences are translated, into which language, and what is missing for it. */
@Composable
fun TranslationSettingsScreen(onBack: () -> Unit, viewModel: TranslationSettingsViewModel = hiltViewModel()) {
    val choice by viewModel.choice.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    SettingsScaffold(
        stringResource(R.string.translator_title),
        onBack,
        actions = { SectionResetButton(SettingsSection.TRANSLATION) },
    ) { padding ->
        // The switch waits for the stored setting instead of showing "on" first.
        val current = choice ?: return@SettingsScaffold
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionCard(title = stringResource(R.string.translator_title)) {
                SwitchRow(
                    label = stringResource(R.string.translator_switch),
                    checked = current.enabled,
                    onChange = viewModel::setEnabled,
                    hint = stringResource(R.string.translator_switch_hint),
                )
                if (current.enabled) {
                    Text(stringResource(R.string.translator_target))
                    Segments(
                        options = TranslationTarget.entries,
                        selected = current.target,
                        label = { stringResource(it.label) },
                        onSelect = viewModel::setTarget,
                    )
                }
                Hint(stringResource(R.string.translator_automatic))
            }
            if (current.enabled) StatusCard(status, onCheckAgain = viewModel::checkAgain)
            Hint(stringResource(R.string.translator_privacy))
        }
    }
}

@Composable
private fun StatusCard(status: TranslatorStatus?, onCheckAgain: () -> Unit) {
    val context = LocalContext.current
    SectionCard(title = stringResource(R.string.translator_status)) {
        if (status == null) {
            Text(stringResource(R.string.translator_checking))
            return@SectionCard
        }
        Text(
            stringResource(status.title),
            color = if (status == TranslatorStatus.READY) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        status.help?.let { Text(stringResource(it)) }
        // Not for an app with a wrong signature: it is not the one the button names.
        if (status != TranslatorStatus.NOT_INSTALLED && status != TranslatorStatus.NOT_TRUSTED) {
            OutlinedButton(onClick = { openTranslator(context) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.translator_open), textAlign = TextAlign.Center)
            }
        }
        if (status != TranslatorStatus.READY) {
            TextButton(onClick = onCheckAgain, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.translator_check_again), textAlign = TextAlign.Center)
            }
        }
    }
}

private fun openTranslator(context: Context) {
    val launch = context.packageManager.getLaunchIntentForPackage(TranslatorApp.PACKAGE) ?: return
    try {
        context.startActivity(launch)
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "Offline Translator could not be opened", e.redacted())
    }
}

private val TranslationTarget.label: Int
    @StringRes get() = when (this) {
        TranslationTarget.ITALIAN -> R.string.translator_italian
        TranslationTarget.ENGLISH -> R.string.translator_english
    }

private val TranslatorStatus.title: Int
    @StringRes get() = when (this) {
        TranslatorStatus.NOT_INSTALLED -> R.string.translator_not_installed
        TranslatorStatus.NOT_TRUSTED -> R.string.translator_not_trusted
        TranslatorStatus.CHINESE_MISSING, TranslatorStatus.TARGET_MISSING -> R.string.translator_models_missing
        TranslatorStatus.NO_ANSWER -> R.string.translator_no_answer
        TranslatorStatus.READY -> R.string.translator_ready
    }

/** What to do about it; null when there is nothing to do. */
private val TranslatorStatus.help: Int?
    @StringRes get() = when (this) {
        TranslatorStatus.NOT_INSTALLED -> R.string.translator_not_installed_help
        TranslatorStatus.NOT_TRUSTED -> R.string.translator_not_trusted_help
        TranslatorStatus.CHINESE_MISSING -> R.string.translator_chinese_missing_help
        TranslatorStatus.TARGET_MISSING -> R.string.translator_italian_missing_help
        TranslatorStatus.NO_ANSWER -> R.string.translator_no_answer_help
        TranslatorStatus.READY -> null
    }

private const val TAG = "TranslationSettings"
