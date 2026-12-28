package com.vpr.screenlate.dictionaries

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.dictionary.api.catalog.CatalogCategory
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker
import com.vpr.screenlate.dictionary.api.imports.ImportTask
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import java.util.UUID
import org.junit.Assert.assertNull
import org.junit.Test

class IntegrityCheckTest {
    private fun dictionary(title: String) = DictionaryEntity(
        title = title, revision = "1", kind = DictionaryKind.TERM, sourceLanguage = "ja", targetLanguage = "en",
        frequencyMode = null, enabled = true, priority = 0, directory = "d", termCount = 1, frequencyCount = 0,
        pitchCount = 0, kanjiCount = 0, mediaCount = 0, isUpdatable = true, indexUrl = null, downloadUrl = null,
        author = null, url = null, description = null, attribution = null, bundled = false, importedAt = 0,
    )

    @Test
    fun `integrity check card drops repaired dictionaries and closes once none remain`() {
        val bundledItem = DamagedDictionary(dictionary("A").copy(id = 1L), repairable = true)
        val personalItem = DamagedDictionary(dictionary("B").copy(id = 2L), repairable = false)
        val state = IntegrityCheckState.Done(verifiedCount = 3, legacyBaselinedCount = 1, damaged = listOf(bundledItem, personalItem))
        assertThat(state.checkedCount).isEqualTo(6)

        val remaining = state.without(setOf(1L)) as IntegrityCheckState.Done
        assertThat(remaining.damaged).containsExactly(personalItem)
        assertNull(remaining.without(setOf(2L)))
    }

    @Test
    fun `integrity check failed state ignores repaired ids`() {
        val failed = IntegrityCheckState.Failed("disk error")
        assertThat(failed.without(setOf(1L, 2L))).isSameInstanceAs(failed)
    }

    @Test
    fun `repairingDictionaryIds gates active repairs while allowing retry after failures`() {
        val bundledEntity = dictionary("A").copy(id = 1L, title = "BundledDict", bundled = true)
        val catalogByEntryEntity = dictionary("A").copy(id = 2L, title = "InstalledTitle", bundled = false)
        val catalogByNameEntity = dictionary("A").copy(id = 3L, title = "Mueller 7 en-ru", bundled = false)
        val damaged = listOf(bundledEntity, catalogByEntryEntity, catalogByNameEntity)

        val catalogEntry = CatalogEntry(
            id = "cat-2",
            title = "Catalog Display Title",
            installedTitle = "InstalledTitle",
            kind = DictionaryKind.TERM,
            declaredCategory = CatalogCategory.MAIN,
            sourceLanguage = "ja",
            targetLanguage = "en",
            downloadUrl = "asset:///bundled/cat2.zip",
            sha256 = "hash2",
        )
        val activeTasks = listOf(
            ImportTask(
                id = UUID.randomUUID(),
                name = "",
                state = ImportTask.State.IMPORTING,
                percent = null,
                titles = emptyList(),
                error = null,
                source = DictionaryImportWorker.SOURCE_BUNDLED,
            ),
            ImportTask(
                id = UUID.randomUUID(),
                name = "Catalog Display Title",
                state = ImportTask.State.IMPORTING,
                percent = 50,
                titles = emptyList(),
                error = null,
                catalogEntry = "cat-2",
            ),
            ImportTask(
                id = UUID.randomUUID(),
                name = "Mueller 7 en-ru",
                state = ImportTask.State.FAILED,
                percent = null,
                titles = emptyList(),
                error = "damaged archive",
            ),
        )

        val repairing = repairingDictionaryIds(
            damaged = damaged,
            bundledRepairableIds = setOf(1L),
            entries = listOf(catalogEntry),
            tasks = activeTasks,
        )
        assertThat(repairing).containsExactly(1L, 2L)

        // Matching a queued/running install by name also disables duplicate repair taps.
        val runningByName = ImportTask(
            id = UUID.randomUUID(),
            name = "Mueller 7 en-ru",
            state = ImportTask.State.QUEUED,
            percent = null,
            titles = emptyList(),
            error = null,
        )
        assertThat(
            repairingDictionaryIds(damaged, bundledRepairableIds = emptySet(), entries = emptyList(), tasks = listOf(runningByName)),
        ).containsExactly(3L)
    }
}
