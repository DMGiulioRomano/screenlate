package com.vpr.screenlate.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vpr.screenlate.overlay.translate.OfflineSentenceTranslation
import com.vpr.screenlate.overlay.translate.TranslationTarget
import com.vpr.screenlate.overlay.translate.TranslatorChoice
import com.vpr.screenlate.overlay.translate.TranslatorSettings
import com.vpr.screenlate.overlay.translate.TranslatorStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The "Sentence translation" page: the choices, and what is missing for a translation. */
@HiltViewModel
class TranslationSettingsViewModel @Inject constructor(
    private val settings: TranslatorSettings,
    translation: OfflineSentenceTranslation,
) : ViewModel() {
    val choice: StateFlow<TranslatorChoice?> =
        settings.choice.stateIn(viewModelScope, SharingStarted.Eagerly, settings.cachedChoice())

    private val checks = MutableStateFlow(0)

    /**
     * What a translation would find now; null while it is being checked. Only while the page is on the screen, so it is
     * checked again on the way back from Offline Translator, where the user downloads its languages.
     */
    val status: StateFlow<TranslatorStatus?> =
        translation.status(recheck = checks).stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    fun setEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setEnabled(enabled) }
    }

    fun setTarget(target: TranslationTarget) {
        viewModelScope.launch { settings.setTarget(target) }
    }

    fun checkAgain() = checks.update { it + 1 }
}
