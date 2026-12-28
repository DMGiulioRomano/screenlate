package com.vpr.screenlate.backup

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.common.settings.LanguageProfilesState
import com.vpr.screenlate.core.ocr.model.OcrModelStore
import com.vpr.screenlate.dictionary.api.DictionaryEngine
import com.vpr.screenlate.dictionary.api.DictionarySet
import com.vpr.screenlate.dictionary.api.ImportedDictionary
import com.vpr.screenlate.dictionary.api.LookupOptions
import com.vpr.screenlate.dictionary.api.catalog.DictionaryCatalog
import com.vpr.screenlate.dictionary.api.languages.DictionaryLanguageDetector
import com.vpr.screenlate.dictionary.api.model.DictionaryStyle
import com.vpr.screenlate.dictionary.api.model.KanjiResult
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.registry.DictionaryDao
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.DictionaryStorage
import com.vpr.screenlate.overlay.fonts.PopupFonts
import com.vpr.screenlate.overlay.settings.OverlaySettingsRepository
import com.vpr.screenlate.overlay.settings.PopupAppearanceRepository
import com.vpr.screenlate.settings.EInkSizes
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test

class BackupManagerTest {
    private val temp: File = Files.createTempDirectory("backup-manager").toFile()

    @After
    fun tearDown() {
        temp.deleteRecursively()
    }

    @Test
    fun `restoring section languages also respects the global selection and the recorded mask`() = runTest {
        val ja = stringPreferencesKey("anki_settings")
        val en = stringPreferencesKey("anki_settings_en")
        val de = stringPreferencesKey("anki_settings_de")
        val store = MemoryStore(mutablePreferencesOf(ja to "keep ja", en to "keep en", de to "keep de"))
        val context = TestContext(File(temp, "partial"))
        val storage = DictionaryStorage(context)
        val repo = DictionaryRepository(FakeDao(), FakeEngine(), storage, store, DictionaryLanguageDetector(context))
        val manager = createManager(context, store, repo, storage)
        val sections = setOf(BackupSection.ANKI)
        val bytes = ByteArrayOutputStream().also {
            BackupArchive.write(it, BackupArchive.Contents(
                manifest = BackupManifest(
                    appVersion = "1.2",
                    createdAt = 1,
                    sections = sections.toList(),
                    languages = listOf("ja", "en", "de"),
                    sectionLanguages = mapOf("ANKI" to listOf("en", "de")),
                ),
                settings = BackupPreferences.encode(mutablePreferencesOf(en to "restore en", de to "replace de")),
                dictionaries = BackupDictionaryList(emptyList()),
            ))
        }.toByteArray()

        manager.restoreFromStream(
            ByteArrayInputStream(bytes), bytes.size.toLong(), sections,
            fontIds = emptySet(), dictionaryIndices = emptySet(), languages = setOf("ja", "en"),
            sectionLanguages = mapOf(BackupSection.ANKI to setOf("ja", "en", "de")),
        )

        val restored = store.data.first()
        assertThat(restored[ja]).isEqualTo("keep ja")
        assertThat(restored[en]).isEqualTo("restore en")
        assertThat(restored[de]).isEqualTo("keep de")
    }

    @Test
    fun `a legacy settings-only language is restored only in its recorded section`() = runTest {
        val enAnki = stringPreferencesKey("anki_settings_en")
        val enLookup = stringPreferencesKey("lookup_scan_length_en")
        val store = MemoryStore(mutablePreferencesOf(enAnki to "old anki", enLookup to "keep lookup"))
        val context = TestContext(File(temp, "legacy-section"))
        val storage = DictionaryStorage(context)
        val repo = DictionaryRepository(FakeDao(), FakeEngine(), storage, store, DictionaryLanguageDetector(context))
        val manager = createManager(context, store, repo, storage)
        val entries = mapOf(
            BackupLayout.MANIFEST to
                """{"appVersion":"1.2","createdAt":0,"sections":["GENERAL","ANKI","LOOKUP"],"languages":["ja"],"sectionLanguages":{"ANKI":["en"]}}""",
            BackupLayout.SETTINGS to BackupPreferences.encode(
                mutablePreferencesOf(enAnki to "new anki", enLookup to "unexpected lookup"),
            ).toString(),
        )
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                for ((name, value) in entries) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(value.toByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()

        manager.restoreFromStream(
            ByteArrayInputStream(bytes), bytes.size.toLong(), setOf(BackupSection.GENERAL, BackupSection.ANKI, BackupSection.LOOKUP),
            fontIds = emptySet(), dictionaryIndices = emptySet(), languages = setOf("ja"),
            sectionLanguages = mapOf(BackupSection.ANKI to setOf("en"), BackupSection.LOOKUP to setOf("en")),
        )

        val restored = store.data.first()
        assertThat(restored[enAnki]).isEqualTo("new anki")
        assertThat(restored[enLookup]).isEqualTo("keep lookup")
        assertThat(LanguageProfiles(store).current().turnedOn).doesNotContain(Language.ENGLISH)
    }

    /** Backups made before the online translators and the AI services were removed. */
    @Test
    fun `an older backup with translators and AI services restores the rest without them`() = runTest {
        val theme = stringPreferencesKey("theme_mode")
        val anki = stringPreferencesKey("anki_settings")
        val store = MemoryStore(mutablePreferencesOf(theme to "LIGHT"))
        val context = TestContext(File(temp, "translators"))
        val storage = DictionaryStorage(context)
        val repo = DictionaryRepository(FakeDao(), FakeEngine(), storage, store, DictionaryLanguageDetector(context))
        val manager = createManager(context, store, repo, storage)
        val template = """{"fields":{"Sentence":"{sentence}","Translation":"{sentence-translation}"}}"""
        val entries = mapOf(
            BackupLayout.MANIFEST to
                """{"format":2,"appVersion":"1.2","createdAt":0,"sections":["GENERAL","ANKI","TRANSLATION","AI"],""" +
                """"languages":["ja"],"sectionLanguages":{"TRANSLATION":["ja"],"AI":["ja"]}}""",
            BackupLayout.SETTINGS to """
                {
                  "theme_mode": {"type": "string", "value": "DARK"},
                  "anki_settings": {"type": "string", "value": ${JsonPrimitive(template)}},
                  "translation_button": {"type": "boolean", "value": true},
                  "translation_services": {"type": "string", "value": "[]"},
                  "translation_favorites": {"type": "stringSet", "value": ["en", "it"]},
                  "translation_external_app": {"type": "string", "value": "com.example.translator"},
                  "ai_profiles": {"type": "string", "value": "[]"},
                  "ai_translation_default": {"type": "boolean", "value": true},
                  "ai_anki_timeout_sec": {"type": "int", "value": 20}
                }
            """.trimIndent(),
        )
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                for ((name, value) in entries) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(value.toByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()

        val head = BackupArchive.readHead(ByteArrayInputStream(bytes))
        assertThat(head.manifest.sections).containsExactly(BackupSection.GENERAL, BackupSection.ANKI).inOrder()

        manager.restoreFromStream(
            ByteArrayInputStream(bytes), bytes.size.toLong(), head.manifest.sections.toSet(),
            fontIds = emptySet(), dictionaryIndices = emptySet(), languages = setOf("ja"),
        )

        val restored = store.data.first()
        assertThat(restored[theme]).isEqualTo("DARK")
        assertThat(restored[anki]).isEqualTo(template)
        assertThat(restored.asMap().keys.map { it.name }.filter { it.startsWith("translation_") || it.startsWith("ai_") }).isEmpty()
    }

    @Test
    fun `truncated backup after head leaves DataStore and dictionaries untouched`() = runTest {
        val existingKey = stringPreferencesKey("theme_mode")
        val store = MemoryStore(mutablePreferencesOf(existingKey to "dark"))
        val ctx = TestContext(File(temp, "app1"))
        val storage = DictionaryStorage(ctx)
        val repo = DictionaryRepository(
            dao = FakeDao(),
            engine = FakeEngine(),
            storage = storage,
            preferences = store,
            languageDetector = DictionaryLanguageDetector(ctx),
        )
        val existingDict = repo.restore(
            testEntity("ExistingDict", "ja"),
            storage.newStagingDirectory().apply { File(this, "data.bin").writeText("ok") },
        )

        val dictDir = File(temp, "source-dict").apply {
            mkdirs()
            val randomBytes = ByteArray(16_384).also { java.util.Random(42).nextBytes(it) }
            File(this, "terms.bin").writeBytes(randomBytes)
        }
        val backupSettings = BackupPreferences.encode(
            mutablePreferencesOf(existingKey to "light", booleanPreferencesKey("e_ink") to true),
            setOf(BackupSection.GENERAL),
            setOf(Language.JAPANESE),
        )
        val fullZip = ByteArrayOutputStream().also { out ->
            BackupArchive.write(
                out,
                BackupArchive.Contents(
                    manifest = BackupManifest(
                        appVersion = "1.2.0",
                        createdAt = 1L,
                        sections = listOf(BackupSection.GENERAL, BackupSection.DICTIONARY_LIST, BackupSection.DICTIONARY_FILES),
                        languages = listOf("ja"),
                    ),
                    settings = backupSettings,
                    dictionaries = BackupDictionaryList(
                        dictionaries = listOf(
                            BackupDictionary(
                                title = "NewDict",
                                revision = "2",
                                kind = DictionaryKind.TERM.name,
                                sourceLanguage = "ja",
                                enabled = true,
                                priority = 0,
                                files = true,
                                bytes = 4096,
                            ),
                        ),
                    ),
                    dictionaryFiles = mapOf(0 to dictDir),
                ),
            )
        }.toByteArray()
        val manager = createManager(ctx, store, repo, storage)

        val centralDirectoryOffset = ByteBuffer.wrap(fullZip).order(ByteOrder.LITTLE_ENDIAN).getInt(fullZip.size - 6)
        for (end in listOf(fullZip.size - 4000, centralDirectoryOffset)) {
            val truncated = fullZip.copyOf(end)
            val error = runCatching {
                manager.restoreFromStream(
                    input = ByteArrayInputStream(truncated),
                    total = truncated.size.toLong(),
                    sections = setOf(BackupSection.GENERAL, BackupSection.DICTIONARY_LIST, BackupSection.DICTIONARY_FILES),
                    fontIds = emptySet(),
                    dictionaryIndices = setOf(0),
                    languages = setOf("ja"),
                )
            }.exceptionOrNull()

            assertThat(error).isNotNull()
            assertThat(store.data.first()[existingKey]).isEqualTo("dark")
            assertThat(repo.getAll().map { it.title }).containsExactly(existingDict.title)
        }
    }

    @Test
    fun `a backup with one damaged file restores everything but its model or dictionary`() = runTest {
        val theme = stringPreferencesKey("theme_mode")
        val sections = setOf(BackupSection.GENERAL, BackupSection.DICTIONARY_LIST, BackupSection.DICTIONARY_FILES)
        fun files(name: String, vararg files: String) = File(temp, name).apply {
            mkdirs()
            files.forEach { File(this, it).writeText("$name $it ".repeat(50)) }
        }
        fun entry(title: String, priority: Int) = BackupDictionary(
            title = title, revision = "1", kind = DictionaryKind.TERM.name, sourceLanguage = "zh", enabled = true, priority = priority, files = true,
        )
        fun backup(models: List<String>): ByteArray = ByteArrayOutputStream().also {
            BackupArchive.write(it, BackupArchive.Contents(
                manifest = BackupManifest(
                    appVersion = "1.2.0",
                    createdAt = 1,
                    sections = sections.toList(),
                    languages = listOf("zh"),
                    models = models.map { id -> BackupModel(id, "1", "paddle", listOf("zh")) },
                ),
                settings = BackupPreferences.encode(mutablePreferencesOf(theme to "light"), setOf(BackupSection.GENERAL), setOf(Language.CHINESE)),
                dictionaries = BackupDictionaryList(listOf(entry("A", 0), entry("B", 1))),
                models = models.associateWith { id -> files(id, "LICENSE", "model.mnn").let { it to it.listFiles()!!.sorted() } },
                dictionaryFiles = mapOf(0 to files("a", "terms.bin"), 1 to files("b", "terms.bin")),
            ))
        }.toByteArray()

        suspend fun restore(name: String, bytes: ByteArray): Triple<RestoreSummary, List<String>, List<String>> {
            val store = MemoryStore(mutablePreferencesOf(theme to "dark"))
            val context = TestContext(File(temp, name))
            val storage = DictionaryStorage(context)
            val repo = DictionaryRepository(FakeDao(), FakeEngine(), storage, store, DictionaryLanguageDetector(context))
            val manager = createManager(context, store, repo, storage)
            val summary = readAroundDamage({ ByteArrayInputStream(bytes) }) { input, damaged ->
                manager.restoreFromStream(
                    input, bytes.size.toLong(), sections, fontIds = emptySet(), dictionaryIndices = setOf(0, 1), languages = setOf("zh"), damaged = damaged,
                )
            }
            assertThat(store.data.first()[theme]).isEqualTo("light")
            return Triple(summary, repo.getAll().map { it.title }, OcrModelStore(context).models.value.map { it.id })
        }

        val (withModels, dictionaries, models) = restore("damaged-model", backup(listOf("detector", "reader")).damaged("models/detector/LICENSE"))
        assertThat(withModels.failed).containsExactly("detector")
        assertThat(models).containsExactly("reader")
        assertThat(dictionaries).containsExactly("A", "B")

        val (withoutModels, left, _) = restore("damaged-dictionary", backup(emptyList()).damaged("dictionary-files/0/terms.bin"))
        assertThat(withoutModels.failed).containsExactly("A")
        assertThat(withoutModels.dictionaryFiles).isEqualTo(1)
        assertThat(left).containsExactly("B")
    }

    @Test
    fun `restoring only Slovak keeps Czech off and its settings untouched while allowing Czech fallback dictionary`() = runTest {
        val csLookupKey = stringPreferencesKey("lookup_scan_length_cs")
        val initialPrefs = mutablePreferencesOf(csLookupKey to "keep-czech")
        LanguageProfiles.write(initialPrefs, LanguageProfilesState(turnedOn = listOf(Language.JAPANESE), active = Language.JAPANESE, starred = emptyList()))
        val store = MemoryStore(initialPrefs)
        val ctx = TestContext(File(temp, "app2"))
        val storage = DictionaryStorage(ctx)
        val repo = DictionaryRepository(
            dao = FakeDao(),
            engine = FakeEngine(),
            storage = storage,
            preferences = store,
            languageDetector = DictionaryLanguageDetector(ctx),
        )
        val csDictDir = File(temp, "cs-dict").apply {
            mkdirs()
            File(this, "terms.bin").writeText("czech-fallback")
        }
        val backupPrefs = mutablePreferencesOf(csLookupKey to "overwritten-czech")
        LanguageProfiles.write(
            backupPrefs,
            LanguageProfilesState(turnedOn = listOf(Language.SLOVAK, Language.CZECH), active = Language.SLOVAK, starred = emptyList()),
        )
        val zipBytes = ByteArrayOutputStream().also { out ->
            BackupArchive.write(
                out,
                BackupArchive.Contents(
                    manifest = BackupManifest(
                        appVersion = "1.2.0",
                        createdAt = 1L,
                        sections = listOf(BackupSection.GENERAL, BackupSection.LOOKUP, BackupSection.DICTIONARY_FILES),
                        languages = listOf("sk", "cs"),
                    ),
                    settings = BackupPreferences.encode(backupPrefs, setOf(BackupSection.GENERAL, BackupSection.LOOKUP), setOf(Language.SLOVAK, Language.CZECH)),
                    dictionaries = BackupDictionaryList(
                        dictionaries = listOf(
                            BackupDictionary(
                                title = "CzechFallback",
                                revision = "1",
                                kind = DictionaryKind.TERM.name,
                                sourceLanguage = "cs",
                                enabled = true,
                                priority = 0,
                                files = true,
                                bytes = 14,
                            ),
                        ),
                    ),
                    dictionaryFiles = mapOf(0 to csDictDir),
                ),
            )
        }.toByteArray()

        val manager = createManager(ctx, store, repo, storage)

        val summary = manager.restoreFromStream(
            input = ByteArrayInputStream(zipBytes),
            total = zipBytes.size.toLong(),
            sections = setOf(BackupSection.GENERAL, BackupSection.LOOKUP, BackupSection.DICTIONARY_FILES),
            fontIds = emptySet(),
            dictionaryIndices = setOf(0),
            languages = setOf("sk"),
        )

        val profilesAfter = LanguageProfiles(store).current()
        assertThat(profilesAfter.turnedOn).contains(Language.SLOVAK)
        assertThat(profilesAfter.turnedOn).doesNotContain(Language.CZECH)
        assertThat(summary.turnedOn).containsExactly(Language.SLOVAK)
        assertThat(store.data.first()[csLookupKey]).isEqualTo("keep-czech")
        assertThat(repo.getAll().map { it.title }).containsExactly("CzechFallback")
    }

    @Test
    fun `startup font sweep waits for the active backup operation`() = runTest {
        val ctx = TestContext(File(temp, "app"))
        val store = MemoryStore()
        val storage = DictionaryStorage(ctx)
        val repo = DictionaryRepository(FakeDao(), FakeEngine(), storage, store, DictionaryLanguageDetector(ctx))
        val manager = createManager(ctx, store, repo, storage)
        val stage = File(ctx.cacheDir, "backup-fonts-active").apply { mkdirs() }
        val unrelated = File(ctx.cacheDir, "other-cache").apply { mkdirs() }

        val release = CompletableDeferred<Unit>()
        val backup = launch(start = CoroutineStart.UNDISPATCHED) { manager.runWhenIdle { release.await() } }
        val sweep = launch(start = CoroutineStart.UNDISPATCHED) { manager.cleanupStagedFonts() }
        assertThat(sweep.isCompleted).isFalse()
        assertThat(stage.isDirectory).isTrue()
        release.complete(Unit)
        backup.join()
        sweep.join()

        assertThat(stage.exists()).isFalse()
        assertThat(unrelated.isDirectory).isTrue()
    }

    private fun createManager(
        ctx: TestContext,
        store: DataStore<Preferences>,
        repo: DictionaryRepository,
        storage: DictionaryStorage,
    ): BackupManager {
        val appSettings = AppSettingsRepository(store)
        val http = OkHttpClient()
        return BackupManager(
            context = ctx,
            preferences = store,
            dictionaries = repo,
            storage = storage,
            fonts = PopupFonts(ctx, http),
            appSettings = appSettings,
            eInkSizes = EInkSizes(appSettings, OverlaySettingsRepository(store), PopupAppearanceRepository(store)),
            profiles = LanguageProfiles(store),
            models = OcrModelStore(ctx),
            catalog = DictionaryCatalog(ctx, http),
            cancelActiveImports = {},
        )
    }

    private class TestContext(base: File) : ContextWrapper(null) {
        private val files = File(base, "files").apply { mkdirs() }
        private val noBackup = File(base, "nobackup").apply { mkdirs() }
        private val cache = File(base, "cache").apply { mkdirs() }
        override fun getFilesDir(): File = files
        override fun getNoBackupFilesDir(): File = noBackup
        override fun getCacheDir(): File = cache
    }

    private fun testEntity(title: String, sourceLanguage: String) = DictionaryEntity(
        title = title,
        revision = "1",
        kind = DictionaryKind.TERM,
        sourceLanguage = sourceLanguage,
        targetLanguage = "en",
        frequencyMode = null,
        enabled = true,
        priority = 0,
        directory = "",
        termCount = 1,
        frequencyCount = 0,
        pitchCount = 0,
        kanjiCount = 0,
        mediaCount = 0,
        isUpdatable = false,
        indexUrl = null,
        downloadUrl = null,
        author = null,
        url = null,
        description = null,
        attribution = null,
        bundled = false,
        importedAt = 0L,
    )

    private class MemoryStore(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
        private val flow = MutableStateFlow(initial)
        override val data: Flow<Preferences> = flow
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(flow.value).also { flow.value = it }
    }

    private class FakeDao : DictionaryDao {
        private val nextId = AtomicLong(1L)
        private val rows = linkedMapOf<Long, DictionaryEntity>()
        private val flow = MutableStateFlow<List<DictionaryEntity>>(emptyList())
        private fun snapshot() = rows.values.sortedWith(compareBy({ it.priority }, { it.id }))
        private fun publish() { flow.value = snapshot() }
        override fun observeAll(): Flow<List<DictionaryEntity>> = flow
        override suspend fun getAll(): List<DictionaryEntity> = synchronized(rows) { snapshot() }
        override suspend fun get(id: Long): DictionaryEntity? = synchronized(rows) { rows[id] }
        override suspend fun findByTitle(title: String): DictionaryEntity? = synchronized(rows) { rows.values.firstOrNull { it.title == title } }
        override suspend fun maxPriority(): Int = synchronized(rows) { rows.values.maxOfOrNull { it.priority } ?: -1 }
        override suspend fun insert(dictionary: DictionaryEntity): Long = synchronized(rows) {
            val id = if (dictionary.id > 0) dictionary.id else nextId.getAndIncrement()
            rows[id] = dictionary.copy(id = id)
            publish()
            id
        }
        override suspend fun update(dictionary: DictionaryEntity) = synchronized(rows) { rows[dictionary.id] = dictionary; publish() }
        override suspend fun update(dictionaries: List<DictionaryEntity>) = synchronized(rows) { dictionaries.forEach { rows[it.id] = it }; publish() }
        override suspend fun delete(dictionary: DictionaryEntity) = synchronized(rows) { rows.remove(dictionary.id); publish() }
    }

    private class FakeEngine : DictionaryEngine {
        override suspend fun import(archive: File, outputDir: File, formsOnly: Boolean): ImportedDictionary = error("unused")
        override suspend fun load(dictionaries: DictionarySet) {}
        override suspend fun lookup(text: String, options: LookupOptions): List<LookupResult> = emptyList()
        override suspend fun styles(): List<DictionaryStyle> = emptyList()
        override suspend fun media(dictionary: String, path: String): ByteArray? = null
        override suspend fun kanji(character: String): KanjiResult = error("unused")
    }
}
