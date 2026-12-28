package com.vpr.screenlate.core.anki.audio

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.MemoryDataStore
import com.vpr.screenlate.core.common.Language
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioFinderTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** What each collection holds for the word, by the collection's name: the clip's name and its reading rank. */
    private val recordings = mutableMapOf<String, List<Pair<String, Int>>>()
    private val asked = mutableListOf<String>()
    private val read = mutableListOf<String>()
    private val damaged = mutableSetOf<String>()

    private lateinit var collections: OfflineAudioCollections
    private lateinit var settings: AudioSettingsRepository
    private lateinit var finder: AudioFinder

    @Before
    fun setUp() {
        collections = OfflineAudioCollections(
            root = folder.newFolder("collections"),
            cache = folder.newFolder("clips"),
            moveFile = { from, to -> Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING) },
            validateDatabase = { _, _, _, _, _ -> },
            readSources = { emptyList() },
        )
        settings = AudioSettingsRepository(MemoryDataStore(), collections)
        finder = AudioFinder(
            settings,
            collections,
            matches = { index, source, _, _, language, _ ->
                val pack = collections.installed.value.single { it.collection.id == source.collectionId }.collection.name
                asked += pack
                recordings[pack].orEmpty().mapIndexed { row, (name, rank) ->
                    AudioCandidate("$index:$row", index, source, name, language,
                        OfflineAudioReference(pack, row.toLong(), pack, rank))
                }
            },
            read = { reference ->
                val id = "${reference.generation}:${reference.rowId}"
                read += id
                if (id in damaged) throw IOException("damaged") else AudioClip(File(id), "opus", reference.generation)
            },
        )
    }

    private val voice = AudioSource(AudioSourceType.TEXT_TO_SPEECH)
    private fun pack(name: String): AudioSource = runBlocking {
        if (collections.installed.value.none { it.collection.name == name }) {
            collections.install(name, Language.JAPANESE, null, UUID.randomUUID()) { it.writeText(name) }
        }
        val id = collections.installed.value.single { it.collection.name == name }.collection.id
        AudioSource(AudioSourceType.OFFLINE_COLLECTION, collectionId = id)
    }
    private fun sources(vararg sources: AudioSource) = runBlocking {
        settings.update(Language.JAPANESE) { it.copy(sources = sources.toList()) }
    }
    private fun find() = runBlocking { finder.find("猫", "ねこ", Language.JAPANESE) }
    private fun pronunciation() = runBlocking { finder.pronunciation("猫", "ねこ", Language.JAPANESE) }

    @Test
    fun `the highest source with a clip wins and the ones below are not asked`() {
        sources(pack("empty"), pack("first"), pack("second"), voice)
        recordings["first"] = listOf("a" to 0)
        recordings["second"] = listOf("b" to 0)

        assertThat(find()?.offlineGeneration).isEqualTo("first")
        assertThat(asked).containsExactly("empty", "first").inOrder()
        assertThat(read).containsExactly("first:0")
    }

    @Test
    fun `a clip of the word's reading comes before one listed without a reading in a higher source`() {
        sources(pack("first"), pack("second"))
        recordings["first"] = listOf("a" to 1)
        recordings["second"] = listOf("b" to 1, "c" to 0)

        assertThat(find()?.file?.path).isEqualTo("second:1")
        recordings["second"] = listOf("b" to 1)
        assertThat(find()?.file?.path).isEqualTo("first:0")
    }

    @Test
    fun `a damaged recording is passed over`() {
        sources(pack("first"), pack("second"))
        recordings["first"] = listOf("a" to 0)
        recordings["second"] = listOf("b" to 0)
        damaged += "first:0"

        assertThat(find()?.offlineGeneration).isEqualTo("second")
    }

    @Test
    fun `without a recording the phone's voice reads the word, also when it is not a source`() {
        val speech = Pronunciation.Speech.of("猫", "ねこ", Language.JAPANESE)
        sources(pack("empty"), voice)
        assertThat(pronunciation()).isEqualTo(speech)
        sources(pack("empty"))
        assertThat(pronunciation()).isEqualTo(speech)
        sources()
        assertThat(pronunciation()).isEqualTo(speech)
        assertThat(find()).isNull()
    }

    @Test
    fun `the phone's voice above the collections reads the word, notes still get the recording`() {
        sources(voice, pack("first"))
        recordings["first"] = listOf("a" to 0)

        assertThat(pronunciation()).isEqualTo(Pronunciation.Speech.of("猫", "ねこ", Language.JAPANESE))
        assertThat(asked).isEmpty()
        assertThat(find()?.offlineGeneration).isEqualTo("first")
    }

    @Test
    fun `the choices list the recordings by reading, then the voice`() = runBlocking<Unit> {
        sources(voice, pack("first"), pack("second"))
        recordings["first"] = listOf("a" to 1)
        recordings["second"] = listOf("b" to 0)

        val candidates = finder.candidates("猫", "ねこ", Language.JAPANESE)
        assertThat(candidates.map { it.name }).containsExactly("b", "a", "").inOrder()
        assertThat(candidates.map { it.sourceIndex }).containsExactly(2, 1, 0).inOrder()
        assertThat(candidates.last().isSpeech).isTrue()
        assertThat(finder.clip(candidates.last())).isNull()
        assertThat(finder.clip(candidates.first())?.offlineGeneration).isEqualTo("second")
    }

    @Test
    fun `testing a source asks only that one`() = runBlocking<Unit> {
        sources(pack("first"), pack("second"))
        recordings["second"] = listOf("b" to 0)

        assertThat(finder.test(pack("second"), "猫", "ねこ", Language.JAPANESE).map { it.name }).containsExactly("b")
        assertThat(asked).containsExactly("second")
        assertThat(finder.test(voice, "猫", "ねこ", Language.JAPANESE).single().isSpeech).isTrue()
    }

    @Test
    fun `chinese text to speech reads the characters`() = runBlocking<Unit> {
        val speech = finder.pronunciation("你好", "nǐ hǎo", Language.CHINESE) as Pronunciation.Speech
        assertThat(speech.text).isEqualTo("你好")
        assertThat(speech.language).isEqualTo(Language.CHINESE)
    }
}
