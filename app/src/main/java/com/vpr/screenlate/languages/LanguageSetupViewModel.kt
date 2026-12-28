package com.vpr.screenlate.languages

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.common.settings.LanguageProfilesState
import com.vpr.screenlate.core.ocr.model.ModelOcrEngine
import com.vpr.screenlate.core.ocr.model.OcrModelChoices
import com.vpr.screenlate.core.ocr.model.OcrModelStore
import com.vpr.screenlate.dictionaries.catalogTargetOrder
import com.vpr.screenlate.dictionary.api.catalog.Catalog
import com.vpr.screenlate.dictionary.api.catalog.CatalogCategory
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.catalog.DictionaryCatalog
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.DictionaryStorage
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * @property missing the mandatory categories the user has to import a file for once the language is on.
 * @property needsForms the language also needs a dictionary with its word forms, which none installed holds.
 * @property modelsToImport the recognition models a file can be imported of, while the app has none for the language.
 * @property installs the entries of the app's own files to install.
 * @property choices the user's ticks by entry id; unset items follow [SetupCategory.ticked].
 * @property mainCandidates the ticked models with a "main" switch, by model id; [mainModel] is the one switched on.
 */
data class LanguageSetupState(
    val language: Language,
    val categories: List<SetupCategory> = emptyList(),
    val choices: Map<String, Boolean> = emptyMap(),
    val missing: List<CatalogCategory> = emptyList(),
    val needsForms: Boolean = false,
    val modelsToImport: List<CatalogEntry> = emptyList(),
    val installs: List<CatalogEntry> = emptyList(),
    val enableDictionaries: Set<Long> = emptySet(),
    val mainCandidates: List<String> = emptyList(),
    val mainModel: String? = null,
    val totals: SetupTotals = SetupTotals(0, 0),
    val freeBytes: Long = Long.MAX_VALUE,
    val loaded: Boolean = false,
) {
    val enoughSpace: Boolean get() = totals.neededBytes <= freeBytes

    val canConfirm: Boolean get() = loaded && enoughSpace
}

/** The setup screen of a language being turned on (route arguments `code` and `firstRun`). */
@HiltViewModel
class LanguageSetupViewModel @Inject constructor(
    savedState: SavedStateHandle,
    catalog: DictionaryCatalog,
    repository: DictionaryRepository,
    private val storage: DictionaryStorage,
    private val switch: LanguageSwitch,
    private val models: OcrModelStore,
    private val modelChoices: OcrModelChoices,
    profiles: LanguageProfiles,
    engines: Set<@JvmSuppressWildcards ModelOcrEngine>,
) : ViewModel() {
    val language: Language = requireNotNull(Language.of(savedState.get<String>(ARG_CODE)))

    /** The country of the language's flag ([LanguageProfilesState.flagCountry]). */
    val flagCountry: StateFlow<String> = profiles.state.map { it.flagCountry(language) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), language.support.flagCountries.first())

    private val firstRun: Boolean = savedState.get<Boolean>(ARG_FIRST_RUN) ?: false
    private val engineIds = engines.mapTo(hashSetOf()) { it.id }

    private val picks = MutableStateFlow(Picks())

    /** The user's ticks by entry id and main model. */
    private data class Picks(val ticks: Map<String, Boolean> = emptyMap(), val main: String? = null)

    val state: StateFlow<LanguageSetupState> = combine(
        combine(catalog.catalog(), repository.dictionaries, models.models, ::Triple),
        picks,
    ) { (catalog, installed, _), picks -> build(catalog, installed, picks) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LanguageSetupState(language))

    private fun build(catalog: Catalog, installed: List<DictionaryEntity>, picks: Picks): LanguageSetupState {
        val choices = picks.ticks
        val available = availableCatalog(catalog, installed) { it.isInstalledIn(models) }
        // Installed dictionaries are listed whatever they translate into.
        val glosses = available.entries.mapNotNull { it.targetLanguage }.distinct()
            .sortedWith(catalogTargetOrder(language.dictionaryCode, Locale.getDefault()))
        val categories = setupCategories(available, language, glosses, installed, choices) { it.isInstalledIn(models) }
        val installs = setupInstalls(categories, choices)
        val candidates = mainModelCandidates(categories, choices, catalog.entries.flatMapTo(hashSetOf()) { it.requires })
        return LanguageSetupState(
            language = language,
            categories = categories,
            choices = choices,
            missing = missingChoices(categories, choices),
            needsForms = CatalogCategory.FORMS in missingCategories(language, installed, catalog),
            modelsToImport = modelsToImport(catalog, available, language, engineIds),
            installs = installs,
            enableDictionaries = setupInstalled(categories, choices, installed),
            mainCandidates = candidates.mapNotNull { it.model },
            mainModel = mainModel(candidates, picks.main),
            totals = setupTotals(installs),
            freeBytes = freeBytes(),
            loaded = true,
        )
    }

    private fun freeBytes(): Long = generateSequence(storage.root) { it.parentFile }.first { it.exists() }.usableSpace

    fun tick(item: SetupItem, ticked: Boolean) {
        picks.update { it.copy(ticks = it.ticks + (item.entry.id to ticked)) }
    }

    /** Switches model [model] on as the main one, or off, which leaves the default one ([mainModel]). */
    fun setMain(model: String, main: Boolean) {
        picks.update { it.copy(main = model.takeIf { main }) }
    }

    private val confirmation = MutableStateFlow(Confirmation.NONE)

    /** How far the confirmation got; it outlives the screen's recreation, e.g. on rotation. */
    val confirmed: StateFlow<Confirmation> = confirmation

    /**
     * Enables ticked installed dictionaries, queues the installs of the other choices and makes the main model the language's, once;
     * later calls do nothing.
     */
    fun confirm() {
        val selected = state.value
        if (!selected.canConfirm) return
        if (!confirmation.compareAndSet(Confirmation.NONE, Confirmation.TURNING_ON)) return
        viewModelScope.launch {
            withContext(NonCancellable) {
                switch.turnOn(language, selected.installs, firstRun, selected.enableDictionaries)
                selected.mainModel?.let { modelChoices.choose(language, it) }
            }
            confirmation.value = Confirmation.QUEUED
        }
    }

    enum class Confirmation { NONE, TURNING_ON, QUEUED }

    companion object {
        const val ARG_CODE = "code"
        const val ARG_FIRST_RUN = "firstRun"
    }
}
