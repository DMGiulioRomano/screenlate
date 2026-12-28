package com.vpr.screenlate.languages

import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.ocr.model.defaultModelRank
import com.vpr.screenlate.dictionary.api.catalog.BUILD_FORMS
import com.vpr.screenlate.dictionary.api.catalog.Catalog
import com.vpr.screenlate.dictionary.api.catalog.CatalogCategory
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity

/**
 * A catalog entry on the setup screen; an [installed] one stays ticked and is not installed again. [requires] are the
 * models it reads only together with (the Paddle detector), installed with it when missing and not listed. An
 * [ownEdition] is a dictionary of the language's own Wiktionary edition listed although the language is not among the
 * chosen gloss languages; it is not ticked by default. A [fallback] item is a dictionary of the language its lookups
 * fall back to (Czech for Slovak, `LanguageSupport.fallbackLanguage`): not ticked by default, and it does not count
 * for a mandatory category.
 */
data class SetupItem(
    val entry: CatalogEntry,
    val installed: Boolean,
    val requires: List<SetupItem> = emptyList(),
    val ownEdition: Boolean = false,
    val fallback: Boolean = false,
) {
    /** The files that ticking it installs: the entry and the missing models it requires. */
    val fileBytes: Long get() = entry.downloadBytes + requires.filterNot { it.installed }.sumOf { it.entry.downloadBytes }
}

/**
 * One category of the setup screen. A [mandatory] category needs a ticked item; its only item is a preselected
 * radio button ([fixed]).
 */
data class SetupCategory(
    val category: CatalogCategory,
    val items: List<SetupItem>,
    val mandatory: Boolean,
) {
    val fixed: Boolean get() = mandatory && items.count { !it.fallback } == 1

    /** The entry id of the one model a language reads with by default ([defaultModelRank]); null in other categories. */
    private val defaultModel: String? =
        if (category == CatalogCategory.OCR_MODEL) items.map { it.entry }.defaultModel()?.id else null

    /**
     * Installed and fixed items always; the others as the user set them ([choices]) or as the catalog recommends,
     * except for an [SetupItem.ownEdition] or a [SetupItem.fallback]. Of the models only the default one, as one is
     * enough to read.
     */
    fun ticked(item: SetupItem, choices: Map<String, Boolean>): Boolean =
        item.installed || (fixed && !item.fallback) || (choices[item.entry.id] ?: tickedByDefault(item))

    private fun tickedByDefault(item: SetupItem): Boolean = when {
        category == CatalogCategory.OCR_MODEL -> item.entry.id == defaultModel
        else -> item.entry.recommended && !item.ownEdition && !item.fallback
    }
}

/** The typical bytes after the installs, and the space they need at most. */
data class SetupTotals(val installedBytes: Long, val neededBytes: Long)

/**
 * [catalog] with the entries the setup screen can offer: those the app carries and the [installed] ones, a model only
 * together with all it requires. Every other dictionary or model comes from a file the user imports.
 */
internal fun availableCatalog(
    catalog: Catalog,
    installed: List<DictionaryEntity>,
    modelInstalled: (CatalogEntry) -> Boolean,
): Catalog {
    fun available(entry: CatalogEntry) = entry.isBundled ||
        if (entry.isModel) modelInstalled(entry) else installed.any { entry.matches(it) || entry.isCutFrom(it) }
    val entries = catalog.entries.filter(::available)
    val models = entries.mapNotNullTo(hashSetOf()) { it.model }
    return catalog.copy(entries = entries.filter { models.containsAll(it.requires) })
}

/**
 * The model files the user can import for [language], while the app can offer it none ([available], see
 * [availableCatalog]); [engines] are the engines the app has.
 */
internal fun modelsToImport(catalog: Catalog, available: Catalog, language: Language, engines: Set<String>): List<CatalogEntry> {
    // A model that others require (a text detector) reads nothing alone.
    val required = catalog.entries.flatMapTo(hashSetOf()) { it.requires }
    if (available.entries.any { it.isModel && it.isFor(language) && it.model !in required }) return emptyList()
    return catalog.entries.filter { it.isModel && it.isFor(language) && it.engine in engines && it !in available.entries }
}

/**
 * The categories of [language]'s setup screen with the gloss languages [glosses]: dictionaries into one of them or
 * into [language] itself (its own Wiktionary edition, after the others), and those without a gloss language
 * (frequency, transcription, the entry's own recognition models). The word forms of a dictionary ([BUILD_FORMS]) are
 * listed only while the whole dictionary is not ticked ([choices]; English, their gloss language, is always offered),
 * as it holds them; their category is not mandatory without them. Categories go in their declared order, a mandatory
 * one even when empty; within one, in the order of [glosses], the recommended first. A model counts
 * as installed when [modelInstalled] says so; a model others require is not listed but goes with them
 * ([SetupItem.requires]). The main dictionaries of the language its lookups fall back to, into [glosses], follow the
 * language's own as [SetupItem.fallback] items.
 */
internal fun setupCategories(
    catalog: Catalog,
    language: Language,
    glosses: List<String>,
    installed: List<DictionaryEntity>,
    choices: Map<String, Boolean> = emptyMap(),
    modelInstalled: (CatalogEntry) -> Boolean = { false },
): List<SetupCategory> {
    val code = language.dictionaryCode
    val fallbackCode = language.support.fallbackLanguage?.dictionaryCode
    fun fallback(entry: CatalogEntry) = !entry.isFor(language) && entry.sourceLanguage == fallbackCode
    val listed = catalog.entries.filter {
        it.build != BUILD_FORMS &&
            (it.isFor(language) && (it.targetLanguage == null || it.targetLanguage in glosses || it.targetLanguage == code) ||
                (fallback(it) && it.category == CatalogCategory.MAIN && it.isReadBy(language) && it.targetLanguage in glosses))
    }
    val withoutForms = setupCategoriesOf(catalog, listed, language, glosses, installed, ::fallback, modelInstalled)
    val ticked = withoutForms.flatMap { category -> category.items.filter { category.ticked(it, choices) }.map { it.entry } }
    val forms = catalog.entries.filter { entry ->
        entry.build == BUILD_FORMS && entry.isFor(language) && ticked.none { entry.isCutFrom(it) }
    }
    if (forms.isEmpty()) return withoutForms
    return setupCategoriesOf(catalog, listed + forms, language, glosses, installed, ::fallback, modelInstalled)
}

private fun setupCategoriesOf(
    catalog: Catalog,
    entries: List<CatalogEntry>,
    language: Language,
    glosses: List<String>,
    installed: List<DictionaryEntity>,
    fallback: (CatalogEntry) -> Boolean,
    modelInstalled: (CatalogEntry) -> Boolean,
): List<SetupCategory> {
    val code = language.dictionaryCode
    val mandatory = catalog.mandatory(language)
    val required = catalog.entries.flatMapTo(hashSetOf()) { it.requires }
    fun requiredItems(entry: CatalogEntry) = entry.requires.mapNotNull { id ->
        val model = entries.firstOrNull { it.isModel && it.model == id } ?: catalog.entries.firstOrNull { it.isModel && it.model == id }
        model?.let { SetupItem(it, modelInstalled(it)) }
    }
    return CatalogCategory.entries.mapNotNull { category ->
        val items = entries.filter { it.category == category && !(it.isModel && it.model in required) }
            .sortedWith(
                compareBy<CatalogEntry> { fallback(it) }
                    .thenBy { entry -> entry.targetLanguage?.let(glosses::indexOf)?.takeIf { it >= 0 } ?: glosses.size }
                    .thenBy { !it.recommended },
            )
            .map { entry ->
                if (entry.isModel) {
                    SetupItem(entry, modelInstalled(entry), requiredItems(entry))
                } else {
                    SetupItem(
                        entry,
                        installed.any { entry.matches(it) || entry.isCutFrom(it) },
                        ownEdition = entry.category == CatalogCategory.MAIN && entry.targetLanguage == code && code !in glosses,
                        fallback = fallback(entry),
                    )
                }
            }
        val needed = category in mandatory && (category != CatalogCategory.FORMS || items.isNotEmpty())
        SetupCategory(category, items, needed).takeIf { items.isNotEmpty() || it.mandatory }
    }
}

/**
 * The ticked on-device models that read the language themselves, each with a "main" switch; a model others require
 * (the Paddle detector) is left out.
 */
internal fun mainModelCandidates(categories: List<SetupCategory>, choices: Map<String, Boolean>, required: Set<String>): List<CatalogEntry> =
    categories.filter { it.category == CatalogCategory.OCR_MODEL }.flatMap { category ->
        category.items.filter { category.ticked(it, choices) && it.entry.model != null && it.entry.model !in required }.map { it.entry }
    }.distinctBy { it.model }

/**
 * The model of [candidates] that becomes the language's on-device model: the user's [pick], a model id, while it is
 * still a candidate, else the default candidate ([defaultModelRank]): one of them is always main.
 */
internal fun mainModel(candidates: List<CatalogEntry>, pick: String?): String? =
    (candidates.firstOrNull { it.model == pick } ?: candidates.defaultModel())?.model

private fun List<CatalogEntry>.defaultModel(): CatalogEntry? = minByOrNull { defaultModelRank(it.recommended, it.engine) }

/** Mandatory categories without a ticked item: the user has to import a file for each. */
internal fun missingChoices(categories: List<SetupCategory>, choices: Map<String, Boolean>): List<CatalogCategory> =
    categories.filter { category ->
        category.mandatory && category.items.none { !it.fallback && category.ticked(it, choices) }
    }
        .map { it.category }

/**
 * The ticked entries to install with the missing models they require, by category and within one the smallest
 * first, so the language works soonest; a model shared by several is installed once.
 */
internal fun setupInstalls(categories: List<SetupCategory>, choices: Map<String, Boolean>): List<CatalogEntry> =
    categories.flatMap { category ->
        category.items.filter { category.ticked(it, choices) }
            .flatMap { item -> (listOf(item) + item.requires).filterNot { it.installed }.map { it.entry } }
            .distinctBy { it.model ?: it.id }
            .sortedBy { it.downloadBytes }
    }

/** Installed copies of ticked entries to enable on confirmation; nothing is installed for them. */
internal fun setupInstalled(
    categories: List<SetupCategory>,
    choices: Map<String, Boolean>,
    installed: List<DictionaryEntity>,
): Set<Long> {
    val selected = categories.flatMap { category -> category.items.filter { it.installed && category.ticked(it, choices) } }
        .filterNot { it.entry.isModel }
    return installed.filter { dictionary -> selected.any { it.entry.matches(dictionary) || it.entry.isCutFrom(dictionary) } }
        .mapTo(linkedSetOf()) { it.id }
}

/**
 * The space after import is the typical one ([CatalogEntry.installedBytes]); the space needed takes the most each
 * dictionary may take ([CatalogEntry.installedBytesAtMost]). Installs come one at a time: the largest archive lies next to
 * everything imported before it is unpacked.
 */
internal fun setupTotals(installs: List<CatalogEntry>): SetupTotals = SetupTotals(
    installedBytes = installs.sumOf { it.installedBytes },
    neededBytes = installs.sumOf { it.installedBytesAtMost } + (installs.maxOfOrNull { it.downloadBytes } ?: 0L),
)
