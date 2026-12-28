package com.vpr.screenlate.core.anki.audio

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.MemoryDataStore
import com.vpr.screenlate.core.common.Language
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Test

class AudioSettingsTest {
    @Test
    fun `the shared audio values travel without Japanese's sources`() {
        val japanese = """{"sources":[{"type":"FORVO"}],"autoPlay":true,"volume":70}"""
        assertThat(SharedAudioSettings.only(japanese)).isEqualTo("""{"autoPlay":true,"volume":70}""")
        assertThat(SharedAudioSettings.only("not json")).isEqualTo("{}")
        // A value missing from the backup is the default, so it goes.
        assertThat(SharedAudioSettings.with("""{"sources":[],"autoPlay":true,"volume":70}""", """{"volume":40}"""))
            .isEqualTo("""{"sources":[],"volume":40}""")
        assertThat(SharedAudioSettings.with(null, japanese)).isEqualTo("""{"autoPlay":true,"volume":70}""")
    }

    @Test
    fun `a language starts with the phone's voice`() = runBlocking<Unit> {
        val repository = AudioSettingsRepository(MemoryDataStore())
        for (language in Language.entries) {
            assertThat(repository.current(language).sources).containsExactly(AudioSource(AudioSourceType.TEXT_TO_SPEECH))
        }
    }

    @Test
    fun `a source type this version does not know is left out, the rest stays`() = runBlocking<Unit> {
        val store = MemoryDataStore()
        store.edit {
            it[stringPreferencesKey("audio_settings")] =
                """{"sources":[{"type":"JISHO"},{"type":"SOME_NEW_SOURCE"},{"type":"TEXT_TO_SPEECH","url":""}],""" +
                """"autoPlay":true,"volume":40}"""
        }
        val loaded = AudioSettingsRepository(store).current(Language.JAPANESE)
        assertThat(loaded.sources).containsExactly(AudioSource(AudioSourceType.TEXT_TO_SPEECH))
        assertThat(loaded.autoPlay).isTrue()
        assertThat(loaded.volume).isEqualTo(40)
    }

    @Test
    fun `settings and backups that hold only online sources go back to the phone's voice`() = runBlocking<Unit> {
        val store = MemoryDataStore()
        store.edit {
            it[stringPreferencesKey("audio_settings_zh")] =
                """{"sources":[{"type":"WIKTIONARY"},{"type":"URL","url":"https://a.example/{term}"}],""" +
                """"offlineCollectionsOnly":true,"regions":["cn"]}"""
            it[stringPreferencesKey("audio_settings_en")] = """{"sources":[]}"""
        }
        val repository = AudioSettingsRepository(store)
        val chinese = repository.current(Language.CHINESE)
        assertThat(chinese.sources).containsExactly(AudioSource(AudioSourceType.TEXT_TO_SPEECH))
        assertThat(chinese.regions).containsExactly("cn")
        // Emptied by the user, not by this version.
        assertThat(repository.current(Language.ENGLISH).sources).isEmpty()
    }

    @Test
    fun `changes made at the same time are all kept`() = runBlocking<Unit> {
        val repository = AudioSettingsRepository(SlowReads())
        listOf(
            async { repository.update(Language.JAPANESE) { it.copy(volume = 30) } },
            async { repository.update(Language.JAPANESE) { it.copy(autoPlay = true) } },
            async { repository.update(Language.JAPANESE) { it.copy(sources = emptyList()) } },
        ).awaitAll()
        val settings = repository.current(Language.JAPANESE)
        assertThat(settings.volume).isEqualTo(30)
        assertThat(settings.autoPlay).isTrue()
        assertThat(settings.sources).isEmpty()
    }

    @Test
    fun `each language has its own sources and shares auto play and volume`() = runBlocking<Unit> {
        val store = MemoryDataStore()
        val repository = AudioSettingsRepository(store)
        assertThat(repository.current(Language.ENGLISH).sources).isEqualTo(AudioSettings.defaultSources())
        repository.update(Language.ENGLISH) { it.copy(sources = emptyList(), volume = 50) }
        repository.update(Language.JAPANESE) { it.copy(autoPlay = true) }
        val english = repository.current(Language.ENGLISH)
        assertThat(english.sources).isEmpty()
        assertThat(english.autoPlay).isTrue()
        assertThat(english.volume).isEqualTo(50)
        val japanese = repository.current(Language.JAPANESE)
        assertThat(japanese.sources).isEqualTo(AudioSettings.defaultSources())
        assertThat(japanese.volume).isEqualTo(50)
        assertThat(repository.volume()).isEqualTo(50)
        assertThat(store.data.first().asMap().keys.map { it.name }).containsExactly("audio_settings", "audio_settings_en")
    }

    @Test
    fun `resetting the shared settings keeps every language's sources`() = runBlocking<Unit> {
        val repository = AudioSettingsRepository(MemoryDataStore())
        repository.update(Language.JAPANESE) { it.copy(sources = emptyList(), autoPlay = true, volume = 40) }
        repository.resetShared()
        val after = repository.current(Language.JAPANESE)
        assertThat(after.sources).isEmpty()
        assertThat(after.autoPlay).isFalse()
        assertThat(after.volume).isEqualTo(100)
        assertThat(repository.current(Language.ENGLISH).sources).isEqualTo(AudioSettings.defaultSources())
    }

    @Test
    fun `offlineSubSources persists per language and survives shared reset and backup merge`() = runBlocking<Unit> {
        val store = MemoryDataStore()
        val repository = AudioSettingsRepository(store)
        val order = listOf("forvo", "shinmeikai8", "nhk16")
        repository.update(Language.JAPANESE) { it.copy(offlineSubSources = order, autoPlay = true, volume = 55) }
        repository.update(Language.ENGLISH) { it.copy(offlineSubSources = listOf("custom_b", "custom_a")) }

        val reopened = AudioSettingsRepository(store)
        assertThat(reopened.current(Language.JAPANESE).offlineSubSources).isEqualTo(order)
        assertThat(reopened.current(Language.ENGLISH).offlineSubSources).containsExactly("custom_b", "custom_a").inOrder()

        reopened.resetShared()
        assertThat(reopened.current(Language.JAPANESE).offlineSubSources).isEqualTo(order)
        assertThat(reopened.current(Language.JAPANESE).autoPlay).isFalse()

        val merged = SharedAudioSettings.with(
            own = """{"offlineSubSources":["forvo","nhk16"],"autoPlay":false,"volume":100}""",
            from = """{"autoPlay":true,"volume":42}""",
        )
        assertThat(merged).contains("\"offlineSubSources\":[\"forvo\",\"nhk16\"]")
        assertThat(merged).contains("\"autoPlay\":true")
        assertThat(merged).contains("\"volume\":42")
    }

    @Test
    fun `reconcileOfflineSources expands legacy wildcard, mixes packs, preserves enabled state, and prunes removed`() {
        val pack1 = InstalledOfflineAudio(
            OfflineAudioCollection("p1", "pack1.tar.xz", Language.JAPANESE, 100L, "g1", sources = listOf("nhk16", "forvo")),
            available = true,
        )
        val pack2 = InstalledOfflineAudio(
            OfflineAudioCollection("p2", "pack2.zip", Language.JAPANESE, 200L, "g2", sources = listOf("forvo")),
            available = true,
        )
        // Legacy wildcard sits below the voice; expands in place respecting legacySubSourceOrder.
        val legacy = listOf(
            AudioSource(AudioSourceType.TEXT_TO_SPEECH),
            AudioSource(AudioSourceType.OFFLINE_COLLECTION),
        )
        val expanded = AudioSettings.reconcileOfflineSources(
            sources = legacy,
            language = Language.JAPANESE,
            packs = listOf(pack1, pack2),
            legacySubSourceOrder = listOf("forvo", "nhk16"),
        )
        assertThat(expanded).containsExactly(
            AudioSource(AudioSourceType.TEXT_TO_SPEECH),
            AudioSource(AudioSourceType.OFFLINE_COLLECTION, collectionId = "p1", subSource = "forvo"),
            AudioSource(AudioSourceType.OFFLINE_COLLECTION, collectionId = "p1", subSource = "nhk16"),
            AudioSource(AudioSourceType.OFFLINE_COLLECTION, collectionId = "p2", subSource = "forvo"),
        ).inOrder()

        // User mixes pack2 Forvo ahead of the voice and disables pack1 Forvo.
        val customized = listOf(
            AudioSource(AudioSourceType.OFFLINE_COLLECTION, collectionId = "p2", subSource = "forvo", enabled = true),
            AudioSource(AudioSourceType.TEXT_TO_SPEECH),
            AudioSource(AudioSourceType.OFFLINE_COLLECTION, collectionId = "p1", subSource = "forvo", enabled = false),
            AudioSource(AudioSourceType.OFFLINE_COLLECTION, collectionId = "p1", subSource = "nhk16", enabled = true),
        )
        // Reconciling with a replaced pack1 that adds shinmeikai8 keeps exact order & enabled state and appends new sub-source after pack1.
        val pack1Replaced = pack1.copy(collection = pack1.collection.copy(sources = listOf("nhk16", "forvo", "shinmeikai8")))
        val afterReplace = AudioSettings.reconcileOfflineSources(customized, Language.JAPANESE, listOf(pack1Replaced, pack2))
        assertThat(afterReplace).containsExactly(
            AudioSource(AudioSourceType.OFFLINE_COLLECTION, collectionId = "p2", subSource = "forvo", enabled = true),
            AudioSource(AudioSourceType.TEXT_TO_SPEECH),
            AudioSource(AudioSourceType.OFFLINE_COLLECTION, collectionId = "p1", subSource = "forvo", enabled = false),
            AudioSource(AudioSourceType.OFFLINE_COLLECTION, collectionId = "p1", subSource = "nhk16", enabled = true),
            AudioSource(AudioSourceType.OFFLINE_COLLECTION, collectionId = "p1", subSource = "shinmeikai8", enabled = true),
        ).inOrder()

        // wordSources skips disabled offline entries.
        assertThat(AudioSettings(sources = afterReplace).wordSources()).isEqualTo(afterReplace.filter { it.enabled })

        // Removing pack1 prunes only pack1 entries.
        val afterRemove = AudioSettings.reconcileOfflineSources(afterReplace, Language.JAPANESE, listOf(pack2))
        assertThat(afterRemove).containsExactly(
            AudioSource(AudioSourceType.OFFLINE_COLLECTION, collectionId = "p2", subSource = "forvo", enabled = true),
            AudioSource(AudioSourceType.TEXT_TO_SPEECH),
        ).inOrder()
    }

    /** Reads suspend before answering, as a file store's do, so changes that read first would interleave. */
    private class SlowReads(private val store: MemoryDataStore = MemoryDataStore()) : DataStore<Preferences> by store {
        override val data: Flow<Preferences> = store.data.onStart { yield() }
    }
}
