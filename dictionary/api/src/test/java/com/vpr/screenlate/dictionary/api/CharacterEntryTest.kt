package com.vpr.screenlate.dictionary.api

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.dictionary.api.characters.CharacterCompositions
import com.vpr.screenlate.dictionary.api.languages.DictionaryLanguageDetector
import com.vpr.screenlate.dictionary.api.model.DictionaryStyle
import com.vpr.screenlate.dictionary.api.model.KanjiEntry
import com.vpr.screenlate.dictionary.api.model.KanjiResult
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.registry.DictionaryDao
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.DictionaryStorage
import com.vpr.screenlate.dictionary.api.settings.LookupSettingsRepository
import java.io.File
import javax.inject.Provider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The entry of one character with and without a character dictionary. */
class CharacterEntryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dictionaries = Dictionaries()
    private var entries = emptyList<KanjiEntry>()
    private lateinit var lookup: DictionaryLookup

    @Before
    fun setUp() {
        val storage = DictionaryStorage(folder.newFolder("files"), folder.newFolder("nobackup"), folder.newFolder("cache"))
        val preferences = MemoryStore()
        val repository =
            DictionaryRepository(dictionaries, Engine(), storage, preferences, DictionaryLanguageDetector(ContextWrapper(null)))
        val compositions = CharacterCompositions { "女\tnǚ\twoman\t女\t\tp\t\t\tA woman\n".toByteArray() }
        lookup = DictionaryLookup(repository, Engine(), LookupSettingsRepository(preferences), compositions, Provider { error("unused") })
        dictionaries.installed = listOf(termDictionary(storage))
    }

    @Test
    fun `a chinese character has its composition without a character dictionary`() = runTest {
        val found = lookup.kanji("女", Language.CHINESE)
        assertThat(found.entries).isEmpty()
        assertThat(found.composition?.hint).isEqualTo("A woman")
        assertThat(lookup.characterEntry("女的", Language.CHINESE)).isEqualTo(found)
    }

    @Test
    fun `a character dictionary's entry has it as well`() = runTest {
        entries = listOf(KanjiEntry("Characters"))
        val found = lookup.characterEntry("女", Language.CHINESE)!!
        assertThat(found.entries).isEqualTo(entries)
        assertThat(found.composition).isNotNull()
    }

    @Test
    fun `a character that nothing knows has no entry`() = runTest {
        assertThat(lookup.kanji("龘", Language.CHINESE).composition).isNull()
        assertThat(lookup.characterEntry("龘", Language.CHINESE)).isNull()
    }

    @Test
    fun `a missing dictionary is not hidden behind a composition`() = runTest {
        dictionaries.installed = emptyList()
        assertThat(lookup.characterEntry("女", Language.CHINESE)).isNull()
        assertThat(lookup.kanji("女", Language.CHINESE).composition).isNotNull()
    }

    @Test
    fun `other languages have no composition`() = runTest {
        assertThat(lookup.kanji("女", Language.JAPANESE).composition).isNull()
        assertThat(lookup.kanji("女", Language.CANTONESE).composition).isNull()
        assertThat(lookup.characterEntry("女", Language.JAPANESE)).isNull()
    }

    private fun termDictionary(storage: DictionaryStorage) = DictionaryEntity(
        id = 1, title = "Words", revision = "1", kind = DictionaryKind.TERM, sourceLanguage = "zh", targetLanguage = "en",
        frequencyMode = null, enabled = true, priority = 0, directory = "words", termCount = 1, frequencyCount = 0,
        pitchCount = 0, kanjiCount = 0, mediaCount = 0, isUpdatable = false, indexUrl = null, downloadUrl = null,
        author = null, url = null, description = null, attribution = null, bundled = false, importedAt = 0,
    ).also {
        // A directory without files counts as a damaged dictionary, which is not searched.
        storage.directoryOf(it).apply { mkdirs() }.resolve("blobs.bin").writeText("words")
    }

    private inner class Engine : DictionaryEngine {
        override suspend fun import(archive: File, outputDir: File, formsOnly: Boolean): ImportedDictionary = error("unused")
        override suspend fun load(dictionaries: DictionarySet) = Unit
        override suspend fun lookup(text: String, options: LookupOptions): List<LookupResult> = emptyList()
        override suspend fun styles(): List<DictionaryStyle> = emptyList()
        override suspend fun media(dictionary: String, path: String): ByteArray? = null
        override suspend fun kanji(character: String): KanjiResult = KanjiResult(character, entries)
    }

    private class MemoryStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    private class Dictionaries : DictionaryDao {
        var installed = emptyList<DictionaryEntity>()
        override fun observeAll(): Flow<List<DictionaryEntity>> = MutableStateFlow(installed)
        override suspend fun getAll(): List<DictionaryEntity> = installed
        override suspend fun get(id: Long): DictionaryEntity? = installed.find { it.id == id }
        override suspend fun findByTitle(title: String): DictionaryEntity? = installed.find { it.title == title }
        override suspend fun maxPriority(): Int = installed.maxOfOrNull { it.priority } ?: -1
        override suspend fun insert(dictionary: DictionaryEntity): Long = error("unused")
        override suspend fun update(dictionary: DictionaryEntity): Unit = error("unused")
        override suspend fun update(dictionaries: List<DictionaryEntity>): Unit = error("unused")
        override suspend fun delete(dictionary: DictionaryEntity): Unit = error("unused")
    }
}
