package com.vpr.screenlate.dictionaries

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.languageName
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.common.settings.LanguageProfilesState
import com.vpr.screenlate.core.ocr.model.InstalledOcrModel
import com.vpr.screenlate.core.ocr.model.OcrModelStore
import com.vpr.screenlate.dictionary.api.DictionaryLookup
import com.vpr.screenlate.dictionary.api.FrequencySort
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.catalog.DictionaryCatalog
import com.vpr.screenlate.dictionary.api.imports.BundledDictionaries
import com.vpr.screenlate.dictionary.api.imports.DictionaryImports
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker
import com.vpr.screenlate.dictionary.api.imports.DictionaryRepair
import com.vpr.screenlate.dictionary.api.imports.DictionaryReset
import com.vpr.screenlate.dictionary.api.imports.ImportTask
import com.vpr.screenlate.dictionary.api.imports.olderThanShipped
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.isFor
import com.vpr.screenlate.dictionary.api.registry.isReadBy
import com.vpr.screenlate.languages.LeftoverModel
import com.vpr.screenlate.languages.ShownLanguage
import com.vpr.screenlate.languages.leftoverCards
import com.vpr.screenlate.overlay.fonts.CssCheck
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.Collator
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A catalog entry with its state relative to the installed dictionaries and running imports; [task] is its queued or
 * running install. [outdated] is an installed copy older than the one the app carries, of the version [shipped]
 * ([olderThanShipped]); the entry does not count as installed then.
 */
data class CatalogItem(
    val entry: CatalogEntry,
    val installed: Boolean,
    val task: ImportTask? = null,
    val outdated: DictionaryEntity? = null,
    val shipped: BundledDictionaries.Copy? = null,
)

/**
 * The entries the app carries ([CatalogEntry.isBundled]) with their installed state and the unfinished import named after
 * each, if any; [shipped] is what the app carries for each, by entry id ([BundledDictionaries.shippedCopies]). The
 * catalog's other dictionaries come from files of the user's and are not listed.
 */
internal fun catalogItems(
    entries: List<CatalogEntry>,
    dictionaries: List<DictionaryEntity>,
    tasks: List<ImportTask>,
    shipped: Map<String, BundledDictionaries.Copy> = emptyMap(),
): List<CatalogItem> {
    val running = tasks.filter { !it.finished }.associateBy { it.name }
    return entries.filter { it.isBundled }.map { entry ->
        val copies = dictionaries.filter(entry::matches)
        // An install is named after the entry, one of an earlier version after the installed dictionary it replaces.
        val task = running[entry.title] ?: copies.firstNotNullOfOrNull { running[it.title] }
        val outdated = olderThanShipped(copies, shipped[entry.id])
        CatalogItem(entry, copies.isNotEmpty() && outdated == null, task, outdated, shipped[entry.id])
    }
}

/** A task's card, or the card the tasks that wait for their turn share. */
internal sealed interface TaskItem {
    val key: Any

    data class One(val task: ImportTask) : TaskItem {
        override val key: Any get() = task.id
    }

    data class Waiting(val tasks: List<ImportTask>) : TaskItem {
        override val key: Any get() = "waiting"
    }
}

/** The cards of [tasks], in their order: two or more that wait for their turn share one card in the place of the first. */
internal fun taskItems(tasks: List<ImportTask>): List<TaskItem> {
    val waiting = tasks.filter { it.state == ImportTask.State.QUEUED }
    if (waiting.size < 2) return tasks.map(TaskItem::One)
    val ids = waiting.mapTo(hashSetOf()) { it.id }
    return tasks.mapNotNull { task ->
        when {
            task.id == waiting.first().id -> TaskItem.Waiting(waiting)
            task.id in ids -> null
            else -> TaskItem.One(task)
        }
    }
}

/**
 * Catalog entries of one kind and language pair. [targetLanguage] is set for term dictionaries only; frequency,
 * pitch and kanji dictionaries are grouped by source language alone.
 */
data class CatalogSection(val kind: DictionaryKind, val targetLanguage: String?, val items: List<CatalogItem>)

data class CatalogGroup(val sourceLanguage: String, val sections: List<CatalogSection>)

/** Names a catalog section of [sourceLanguage] for its open or closed state. */
internal fun CatalogSection.key(sourceLanguage: String): String = "$sourceLanguage/$kind/${targetLanguage.orEmpty()}"

/**
 * Whether a catalog section is open before the user opens or closes it: the translations into the interface language
 * ([interfaceLanguage], its code), and a section with an install under way, an old copy to replace or a dictionary that
 * is not installed, as one the user deleted comes back only from here.
 */
internal fun CatalogSection.openByDefault(interfaceLanguage: String): Boolean =
    (kind == DictionaryKind.TERM && targetLanguage == interfaceLanguage) ||
        items.any { it.task != null || it.outdated != null || !it.installed }

/**
 * A source language's catalog as the page shows it: [main] are the translations into English, into the language
 * itself and into the interface language (and those without a target language), in the catalog's order; [otherTargets]
 * are the other translation languages, under one heading; [kinds] are the frequency, pitch and kanji sections.
 */
internal data class CatalogLayout(
    val main: List<CatalogSection>,
    val otherTargets: List<CatalogSection>,
    val kinds: List<CatalogSection>,
) {
    /** Opens by itself when one of its languages would. */
    fun otherTargetsOpenByDefault(interfaceLanguage: String): Boolean = otherTargets.any { it.openByDefault(interfaceLanguage) }
}

internal fun CatalogGroup.layout(interfaceLanguage: String): CatalogLayout {
    val mainTargets = setOf("en", sourceLanguage, interfaceLanguage)
    val (terms, kinds) = sections.partition { it.kind == DictionaryKind.TERM }
    val (main, others) = terms.partition { it.targetLanguage == null || it.targetLanguage in mainTargets }
    return CatalogLayout(main, others, kinds)
}

/** Names the heading over a source language's [CatalogLayout.otherTargets] for its open or closed state. */
internal fun CatalogGroup.otherTargetsKey(): String = "$sourceLanguage/other-targets"

/** Installed dictionaries of one kind, in priority order. */
data class InstalledSection(val kind: DictionaryKind, val dictionaries: List<DictionaryEntity>)

/**
 * Installed dictionaries and recognition models of a language that is not turned on, or that the app does not support;
 * lookups do not use them. [bytes] is what the dictionaries take, null until their files are measured.
 */
data class OtherLanguage(
    val code: String,
    val dictionaries: List<DictionaryEntity>,
    val bytes: Long?,
    val models: List<LeftoverModel> = emptyList(),
)

data class DictionariesState(
    /** Every installed dictionary, in priority order. */
    val all: List<DictionaryEntity> = emptyList(),
    /** The dictionaries of the [shown] language and those without a language. */
    val installed: List<InstalledSection> = emptyList(),
    val others: List<OtherLanguage> = emptyList(),
    val shown: Language = Language.JAPANESE,
    val tasks: List<ImportTask> = emptyList(),
    /** What the [tasks] are called on their cards, by task id ([ImportTask.shownName]). */
    val taskNames: Map<UUID, String> = emptyMap(),
    val catalog: List<CatalogGroup> = emptyList(),
    /** The frequency dictionary that sorts the [shown] language's results. */
    val sortDictionaryId: Long? = null,
    /** Website and download links by dictionary id. */
    val links: Map<Long, DictionaryLinks> = emptyMap(),
    /** Hosts that the styles of a switched on dictionary load files from, by dictionary title. */
    val remoteCss: Map<String, List<String>> = emptyMap(),
    /** Ids of the dictionaries whose files are gone. */
    val withoutFiles: Set<Long> = emptySet(),
    /** Subset of [withoutFiles] whose archive the app carries; the others need the user's file again. */
    val bundledRepairableIds: Set<Long> = emptySet(),
    /** Subset of [withoutFiles] that already have a repair import queued/running. */
    val repairingIds: Set<Long> = emptySet(),
    /** Bytes on disk by dictionary id, for the dictionaries in [others]; empty until measured. */
    val sizes: Map<Long, Long> = emptyMap(),
    /** The recognition models in [others], by language code. */
    val otherModels: Map<String, List<LeftoverModel>> = emptyMap(),
    val profiles: LanguageProfilesState = LanguageProfilesState.DEFAULT,
    val loaded: Boolean = false,
) {
    /** The turned-on languages, for which the last dictionary with definitions stays on. */
    val languages: List<Language> get() = profiles.turnedOn
}

@HiltViewModel
class DictionariesViewModel @Inject constructor(
    private val repository: DictionaryRepository,
    private val imports: DictionaryImports,
    private val bundled: BundledDictionaries,
    private val lookup: DictionaryLookup,
    private val dictionaryRepair: DictionaryRepair,
    private val dictionaryReset: DictionaryReset,
    private val cache: DictionariesStateCache,
    private val catalog: DictionaryCatalog,
    private val profiles: LanguageProfiles,
    private val store: OcrModelStore,
    savedState: SavedStateHandle,
) : ViewModel() {
    private val shownLanguage = ShownLanguage(profiles, viewModelScope)
        .apply { Language.of(savedState.get<String>(ARG_LANGUAGE))?.let(::show) }
    private val copyError = MutableStateFlow<String?>(null)
    private val mutableDeleteError = MutableStateFlow<String?>(null)
    private val integrityCheck = MutableStateFlow<IntegrityCheckState?>(null)

    /** Null until the user checks dictionary integrity. */
    val integrityState: StateFlow<IntegrityCheckState?> = integrityCheck

    val state: StateFlow<DictionariesState> = combine(
        repository.dictionaries,
        imports.tasks,
        // Reading the versions the app carries opens its archives; the list does not wait for them.
        catalog.entries().combine(flow { emit(bundled.shippedCopies()) }.onStart { emit(emptyMap()) }, ::Pair),
        combine(repository.sortDictionaryIds(), profiles.state, shownLanguage.language, ::Triple),
        // Reading the styles loads the engine and checking files takes a moment; the list does not wait for them.
        combine(
            repository.dictionaries,
            profiles.state.map { it.turnedOn }.distinctUntilChanged(),
            store.models,
            repository.integrityChanges,
            shownLanguage.language,
        ) { dictionaries, turnedOn, models, _, shown ->
            FileCheckInputs(dictionaries, turnedOn, models, shown)
        }
            .map { (dictionaries, turnedOn, models, shown) ->
                val missing = withoutFilesList()
                val missingIds = missing.mapTo(hashSetOf()) { it.id }
                val bundledRepairable = missing.filter { dictionaryRepair.isRepairableFromBundle(it) }.mapTo(hashSetOf()) { it.id }
                FileChecks(
                    remoteCss(shown),
                    missingIds,
                    bundledRepairable,
                    sizes(ofOtherLanguages(dictionaries, turnedOn)),
                    leftoverCards(turnedOn, catalog.local(), models, Locale.getDefault()),
                )
            }
            .onStart {
                emit(
                    cache.last?.let {
                        FileChecks(it.remoteCss, it.withoutFiles, it.bundledRepairableIds, it.sizes, it.otherModels)
                    } ?: FileChecks(),
                )
            },
    ) { dictionaries, tasks, (entries, shipped), (sortIds, profileState, shown), checks ->
        val items = catalogItems(entries, dictionaries, tasks, shipped)
        val shownDictionaries = dictionaries.filter { it.isReadBy(shown) }
        val damagedDictionaries = checks.withoutFiles.mapNotNull { id -> dictionaries.firstOrNull { it.id == id } }
        DictionariesState(
            all = dictionaries,
            installed = DictionaryKind.entries.mapNotNull { kind ->
                shownDictionaries.filter { it.kind == kind }.takeIf { it.isNotEmpty() }?.let { InstalledSection(kind, it) }
            },
            others = otherLanguages(dictionaries, profileState.turnedOn, checks.sizes, checks.models),
            shown = shown,
            tasks = tasks.filter { !it.finished || it.state == ImportTask.State.FAILED },
            taskNames = tasks.associate { it.id to it.shownName(entries) },
            catalog = groupCatalog(items.filter { !it.entry.isModel && it.entry.isReadBy(shown) }, shown),
            sortDictionaryId = sortDictionaryId(shownDictionaries.filter { it.id !in checks.withoutFiles }, sortIds[shown]),
            links = dictionaries.associate { dictionary ->
                dictionary.id to DictionaryLinks.of(dictionary, entries.firstOrNull { it.matches(dictionary) })
            },
            remoteCss = checks.remoteCss,
            withoutFiles = checks.withoutFiles,
            bundledRepairableIds = checks.bundledRepairable + checks.withoutFiles.filter { id ->
                // A copy installed before the app carried the dictionary is replaced from the app as well.
                dictionaries.firstOrNull { it.id == id }?.let { copy -> entries.any { it.isBundled && it.matches(copy) } } == true
            },
            repairingIds = repairingDictionaryIds(damagedDictionaries, checks.bundledRepairable, entries, tasks),
            sizes = checks.sizes,
            otherModels = checks.models,
            profiles = profileState,
            loaded = true,
        )
    }
        // Matching the catalog and checking the styles' CSS take milliseconds; the main thread only gets the result.
        .flowOn(Dispatchers.Default)
        .onEach { cache.last = it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), cache.last ?: DictionariesState())

    /** Only the currently shown language's loaded dictionaries are checked, avoiding engine reloads across all languages. */
    private suspend fun remoteCss(language: Language): Map<String, List<String>> = try {
        lookup.styles(language)
            .associate { style -> style.dictionary to CssCheck.remoteFiles(style.css).map { it.detail }.distinct() }
            .filterValues { it.isNotEmpty() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The ⚠ for remote files is left out until the next registry change; the list itself still shows.
        Log.w(TAG, "Cannot check dictionary styles for remote files", e.redacted())
        emptyMap()
    }

    private suspend fun sizes(dictionaries: List<DictionaryEntity>): Map<Long, Long> = try {
        repository.sizes(dictionaries)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyMap()
    }

    /** Shows the dictionaries and the catalog of a turned-on [language]. */
    fun show(language: Language) = shownLanguage.show(language)

    private suspend fun withoutFilesList(): List<DictionaryEntity> = try {
        repository.missingFiles()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    /** The step of a running dictionary reset; null when none runs. */
    val resetPhase: StateFlow<DictionaryReset.Phase?> = dictionaryReset.phase

    /** Why the last dictionary reset failed; null when it did not or the message was dismissed. */
    val resetError: StateFlow<String?> = dictionaryReset.error

    fun dismissResetError() = dictionaryReset.dismissError()

    /** Whether a reset was given up after the app died during it twice. */
    val resetGaveUp: StateFlow<Boolean> =
        dictionaryReset.gaveUp.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun dismissResetGaveUp() {
        viewModelScope.launch { dictionaryReset.dismissGaveUp() }
    }

    /** Why the last delete failed; null when it did not or the message was dismissed. */
    val deleteError: StateFlow<String?> = mutableDeleteError

    fun dismissDeleteError() {
        mutableDeleteError.value = null
    }

    /** Error from copying a picked file, before the import is queued. */
    val importError: StateFlow<String?> = copyError

    fun importFrom(uri: Uri) {
        viewModelScope.launch {
            runCatching { imports.importFrom(uri) }.onFailure { copyError.value = it.message ?: it.javaClass.simpleName }
        }
    }

    fun dismissImportError() {
        copyError.value = null
    }

    /** Installs a dictionary the app carries. */
    fun install(entry: CatalogEntry) {
        viewModelScope.launch { imports.install(entry) }
    }

    /** Replaces [copy], an old build of [entry], with the one the app carries, in its place. */
    fun replace(entry: CatalogEntry, copy: DictionaryEntity) {
        viewModelScope.launch { imports.install(entry, replaces = copy.id) }
    }

    fun setEnabled(dictionary: DictionaryEntity, enabled: Boolean) {
        viewModelScope.launch { repository.setEnabled(dictionary.id, enabled) }
    }

    /** Applies a new order to the dictionaries of one section; every other dictionary keeps its place. */
    fun reorder(ordered: List<DictionaryEntity>) {
        viewModelScope.launch { repository.reorder(reordered(state.value.all, ordered).map { it.id }) }
    }

    fun setLanguages(dictionary: DictionaryEntity, source: String?, target: String?) {
        viewModelScope.launch { repository.setLanguages(dictionary.id, source, target) }
    }

    /**
     * Sorts the results of [dictionary]'s language by it: the shown language's when it reads the dictionary (one without
     * a language, or a Serbo-Croatian one for Croatian or Serbian), else the first language that does.
     */
    fun setSortDictionary(dictionary: DictionaryEntity) {
        val shown = shownLanguage.language.value
        val language = shown.takeIf { dictionary.isFor(it) } ?: Language.ofDictionaries(dictionary.sourceLanguage) ?: shown
        viewModelScope.launch {
            repository.setSortDictionary(language, dictionary.id)
        }
    }

    fun setSortMode(id: Long) {
        val language = shownLanguage.language.value
        viewModelScope.launch {
            repository.setSortDictionary(language, id)
        }
    }

    fun checkIntegrity() {
        integrityCheck.value = IntegrityCheckState.Checking
        viewModelScope.launch {
            try {
                val summary = dictionaryRepair.verifyIntegrity()
                val entries = catalog.entries().first()
                val damaged = summary.damaged.map { dictionary ->
                    DamagedDictionary(
                        dictionary = dictionary,
                        repairable = dictionaryRepair.isRepairableFromBundle(dictionary) || entries.any { it.isBundled && it.matches(dictionary) },
                    )
                }
                integrityCheck.value = IntegrityCheckState.Done(
                    verifiedCount = summary.verifiedCount,
                    legacyBaselinedCount = summary.legacyBaselinedCount,
                    damaged = damaged,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Checking dictionary integrity failed", e)
                integrityCheck.value = IntegrityCheckState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun dismissIntegrityCheck() {
        integrityCheck.value = null
    }

    /** Installs [dictionary] again from the app, when the app carries it. */
    fun repairDictionary(dictionary: DictionaryEntity) = repairAll(listOf(dictionary))

    fun repairAll(damaged: List<DictionaryEntity>) {
        viewModelScope.launch {
            val (ownInstalls, others) = damaged.partition { dictionaryRepair.isRepairableFromBundle(it) }
            if (ownInstalls.isNotEmpty()) dictionaryRepair.repairBundled(ownInstalls)
            val entries = catalog.entries().first()
            val reinstalled = others.filter { dictionary ->
                val entry = entries.firstOrNull { it.isBundled && it.matches(dictionary) }
                if (entry != null) imports.install(entry, replaces = dictionary.id)
                entry != null
            }
            removeFromIntegrityCard((ownInstalls + reinstalled).mapTo(hashSetOf()) { it.id })
        }
    }

    private fun removeFromIntegrityCard(repairedIds: Set<Long>) {
        val current = integrityCheck.value ?: return
        integrityCheck.value = current.without(repairedIds)
    }

    fun delete(dictionary: DictionaryEntity) {
        viewModelScope.launch {
            // Leaving the screen must not stop a delete halfway; finding the bundled archive takes a while.
            withContext(NonCancellable) {
                try {
                    if (dictionary.bundled) bundled.markDeleted(dictionary.title)
                    repository.delete(dictionary.id)
                    removeFromIntegrityCard(setOf(dictionary.id))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // E.g. a full storage, where the settings or the registry cannot be written.
                    Log.w(TAG, "Deleting a dictionary failed", e)
                    mutableDeleteError.value = e.message ?: e.javaClass.simpleName
                }
            }
        }
    }

    /** Removes a finished [task] from the list. */
    fun dismiss(task: ImportTask) {
        viewModelScope.launch { imports.dismiss(task.id) }
    }

    /** Queues a failed install again; see [ImportTask.resumable]. */
    fun resume(task: ImportTask) {
        viewModelScope.launch { imports.resume(task.id) }
    }

    /** Starts the bundled install that stopped after the app died during it twice; see [ImportTask.paused]. */
    fun retryBundledInstall(task: ImportTask) {
        viewModelScope.launch {
            bundled.resumeInstall()
            imports.dismiss(task.id)
            imports.installBundled()
        }
    }

    /** Cancels one queued or running import; the others go on. */
    fun cancel(task: ImportTask) {
        viewModelScope.launch { imports.cancel(task.id) }
    }

    /** Cancels the [tasks] of the waiting card; the others go on. */
    fun cancelAll(tasks: List<ImportTask>) {
        viewModelScope.launch { tasks.forEach { imports.cancel(it.id) } }
    }

    companion object {
        const val ARG_LANGUAGE = "language"
    }
}

private const val TAG = "Dictionaries"

/** Inputs that trigger [FileChecks] recalculation. */
private data class FileCheckInputs(
    val dictionaries: List<DictionaryEntity>,
    val turnedOn: List<Language>,
    val models: List<InstalledOcrModel>,
    val shown: Language,
)

/** Results of the checks that read files, which the list does not wait for. */
private data class FileChecks(
    val remoteCss: Map<String, List<String>> = emptyMap(),
    val withoutFiles: Set<Long> = emptySet(),
    val bundledRepairable: Set<Long> = emptySet(),
    val sizes: Map<Long, Long> = emptyMap(),
    val models: Map<String, List<LeftoverModel>> = emptyMap(),
)

/** A dictionary with damaged files; a [repairable] one is installed again from the app, any other needs its file. */
data class DamagedDictionary(val dictionary: DictionaryEntity, val repairable: Boolean)

sealed interface IntegrityCheckState {
    data object Checking : IntegrityCheckState
    data class Failed(val error: String) : IntegrityCheckState
    data class Done(
        val verifiedCount: Int,
        val legacyBaselinedCount: Int,
        val damaged: List<DamagedDictionary>,
    ) : IntegrityCheckState {
        val checkedCount: Int get() = verifiedCount + legacyBaselinedCount + damaged.size
    }

    fun without(repairedIds: Set<Long>): IntegrityCheckState? {
        val done = this as? Done ?: return this
        val remaining = done.damaged.filterNot { it.dictionary.id in repairedIds }
        return if (remaining.isEmpty()) null else done.copy(damaged = remaining)
    }
}

/**
 * [all] with the dictionaries of [ordered] in its order, in the places they held; the others stay where they are, so a
 * new order among one language's dictionaries leaves the other languages' alone.
 */
internal fun reordered(all: List<DictionaryEntity>, ordered: List<DictionaryEntity>): List<DictionaryEntity> {
    val moved = ordered.mapTo(hashSetOf()) { it.id }
    val next = ordered.iterator()
    return all.map { if (it.id in moved && next.hasNext()) next.next() else it }
}

/**
 * The frequency dictionary that sorts a language's results: the [stored] choice while it is among the enabled frequency
 * dictionaries of [dictionaries], otherwise the first of them, as lookups do.
 */
internal fun sortDictionaryId(dictionaries: List<DictionaryEntity>, stored: Long?): Long? {
    val frequencies = dictionaries.filter { it.enabled && it.frequencyCount > 0 }
    val rankBased = frequencies.filter { FrequencySort.isRankBased(it.frequencyMode) }
    if (FrequencySort.isAggregateId(stored) && rankBased.size >= 2) return stored
    return (frequencies.firstOrNull { it.id == stored } ?: frequencies.firstOrNull())?.id
}

/** Dictionaries with a source language that no turned-on language reads ([isReadBy]). */
private fun ofOtherLanguages(dictionaries: List<DictionaryEntity>, turnedOn: List<Language>): List<DictionaryEntity> =
    dictionaries.filter { dictionary -> dictionary.sourceLanguage != null && turnedOn.none { dictionary.isReadBy(it) } }

/**
 * Dictionaries with a source language that is not turned on and the [models] left by such languages, by language,
 * ordered by the language's name.
 */
internal fun otherLanguages(
    dictionaries: List<DictionaryEntity>,
    turnedOn: List<Language>,
    sizes: Map<Long, Long>,
    models: Map<String, List<LeftoverModel>> = emptyMap(),
): List<OtherLanguage> {
    val locale = Locale.getDefault()
    val byLanguage = ofOtherLanguages(dictionaries, turnedOn).groupBy { it.sourceLanguage!! }
    return (byLanguage.keys + models.keys)
        .map { code ->
            val list = byLanguage[code].orEmpty()
            val bytes = list.map { sizes[it.id] }.takeIf { it.all { size -> size != null } }?.sumOf { it!! }
            OtherLanguage(code, list, bytes, models[code].orEmpty())
        }
        .sortedWith(compareBy(Collator.getInstance(locale)) { languageName(it.code, locale) })
}

/**
 * Source language, then term dictionaries by target language, then the other kinds. The [active] language's
 * dictionaries come first, then those for the interface language.
 */
private fun groupCatalog(items: List<CatalogItem>, active: Language): List<CatalogGroup> {
    val locale = Locale.getDefault()
    val userLanguage = locale.language
    return items.groupBy { it.entry.sourceLanguage }
        .toSortedMap(compareBy<String> { it != active.dictionaryCode }.thenBy { it != userLanguage }.thenBy { it })
        .map { (source, sourceItems) ->
            val terms = sourceItems.filter { it.entry.kind == DictionaryKind.TERM }
                .groupBy { it.entry.targetLanguage }
                .toSortedMap(catalogTargetOrder(source, locale))
                .map { (target, targetItems) -> CatalogSection(DictionaryKind.TERM, target, targetItems) }
            val others = DictionaryKind.entries.filter { it != DictionaryKind.TERM }.mapNotNull { kind ->
                sourceItems.filter { it.entry.kind == kind }.takeIf { it.isNotEmpty() }?.let { CatalogSection(kind, null, it) }
            }
            CatalogGroup(source, terms + others)
        }
}

/** Damaged dictionaries whose repair (the bundled install or one of its own) already has an active import task. */
internal fun repairingDictionaryIds(
    damaged: List<DictionaryEntity>,
    bundledRepairableIds: Set<Long>,
    entries: List<CatalogEntry>,
    tasks: List<ImportTask>,
): Set<Long> {
    if (damaged.isEmpty() || tasks.isEmpty()) return emptySet()
    val active = tasks.filterNot { it.finished }
    if (active.isEmpty()) return emptySet()
    val bundledInFlight = active.any { it.source == DictionaryImportWorker.SOURCE_BUNDLED }
    return damaged.mapNotNullTo(hashSetOf()) { dictionary ->
        val inFlight = (dictionary.id in bundledRepairableIds && bundledInFlight) ||
            active.any { task ->
                task.name == dictionary.title ||
                    (task.catalogEntry != null && entries.any { it.id == task.catalogEntry && it.matches(dictionary) })
            }
        dictionary.id.takeIf { inFlight }
    }
}
