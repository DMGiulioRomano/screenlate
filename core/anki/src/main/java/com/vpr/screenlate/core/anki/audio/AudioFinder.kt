package com.vpr.screenlate.core.anki.audio

import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A pronunciation of an installed collection, copied to a file of its own. */
data class AudioClip(val file: File, val extension: String, val offlineGeneration: String)

/**
 * A pronunciation a source offers, not read yet. [id] is stable for the same sources and term.
 *
 * @property name the speaker or file name when the source has one, otherwise empty.
 * @property language the language of the lookup that found it.
 * @property offline the recording in its collection; null for text-to-speech, which has nothing to read.
 */
data class AudioCandidate(
    val id: String,
    val sourceIndex: Int,
    val source: AudioSource,
    val name: String,
    val language: Language,
    val offline: OfflineAudioReference? = null,
) {
    val isSpeech: Boolean get() = source.type == AudioSourceType.TEXT_TO_SPEECH
}

/** What to play for a term. */
sealed interface Pronunciation {
    data class Clip(val clip: AudioClip) : Pronunciation

    /** Read [text] aloud with the system's text-to-speech. */
    data class Speech(val text: String, val language: Language) : Pronunciation {
        companion object {
            /** A word read aloud in the form its language's voices read best (`LanguageSupport.speechText`). */
            fun of(term: String, reading: String, language: Language) =
                Speech(language.support.speechText(term, reading), language)
        }
    }
}

/**
 * Finds word audio in the collections installed on the phone. The highest source in the list with a clip wins; a clip
 * of the word's own reading comes before one a collection lists without a reading.
 */
@Singleton
class AudioFinder internal constructor(
    private val settings: AudioSettingsRepository,
    private val offlineCollections: OfflineAudioCollections,
    private val matches: (Int, AudioSource, String, String, Language, List<String>) -> List<AudioCandidate>,
    private val read: (OfflineAudioReference) -> AudioClip?,
) {
    @Inject
    constructor(settings: AudioSettingsRepository, offlineCollections: OfflineAudioCollections) :
        this(settings, offlineCollections, offlineCollections::matches, offlineCollections::materialize)

    /** The first clip of the sources in priority order, for notes; text-to-speech is skipped. */
    suspend fun find(term: String, reading: String, language: Language): AudioClip? = withContext(Dispatchers.IO) {
        offlineCollections.refresh()
        var withoutReading: AudioClip? = null
        for (found in clips(term, reading, language, settings.current(language))) {
            val (exact, others) = found.partition { it.offline?.readingRank == 0 }
            exact.firstNotNullOfOrNull(::materialize)?.let { return@withContext it }
            withoutReading = withoutReading ?: others.firstNotNullOfOrNull(::materialize)
        }
        withoutReading
    }

    /** What to play: a clip of the sources, or text-to-speech when it is the first source or no source has a clip. */
    suspend fun pronunciation(term: String, reading: String, language: Language): Pronunciation {
        val speech = Pronunciation.Speech.of(term, reading, language)
        if (settings.current(language).wordSources().firstOrNull()?.type == AudioSourceType.TEXT_TO_SPEECH) return speech
        return find(term, reading, language)?.let(Pronunciation::Clip) ?: speech
    }

    /** Everything the sources offer for a term, the clips first, for choosing one; [clip] reads it. */
    suspend fun candidates(term: String, reading: String, language: Language): List<AudioCandidate> =
        withContext(Dispatchers.IO) {
            offlineCollections.refresh()
            val profile = settings.current(language)
            val recordings = clips(term, reading, language, profile).flatten().sortedBy { it.offline?.readingRank ?: 0 }
            val voices = profile.wordSources().withIndex()
                .filter { it.value.type == AudioSourceType.TEXT_TO_SPEECH }
                .map { (index, source) -> speechOf(index, source, language) }
            recordings.toList() + voices
        }

    /** What one source offers for a term, for testing it in the settings. */
    suspend fun test(source: AudioSource, term: String, reading: String, language: Language): List<AudioCandidate> =
        withContext(Dispatchers.IO) {
            if (source.type == AudioSourceType.TEXT_TO_SPEECH) return@withContext listOf(speechOf(0, source, language))
            offlineCollections.refresh()
            matches(0, source, term, reading, language, settings.current(language).offlineSubSources)
        }

    /** A candidate's clip; null when its collection is gone or damaged, or for text-to-speech. */
    suspend fun clip(candidate: AudioCandidate): AudioClip? = withContext(Dispatchers.IO) { materialize(candidate) }

    fun collectionVersions(language: Language): List<String> =
        offlineCollections.installed.value
            .filter { it.available && it.collection.language == language }.map { it.collection.generation }

    fun offlineCollectionCount(language: Language): Int =
        offlineCollections.installed.value.count { it.available && it.collection.language == language }

    suspend fun canReuse(clip: AudioClip, language: Language): Boolean {
        if (!clip.file.isFile) return false
        return withContext(Dispatchers.IO) { clip.offlineGeneration in offlineCollections.generations(language) }
    }

    /** The clips of each source in priority order; a source is asked when its clips are needed. */
    private fun clips(term: String, reading: String, language: Language, profile: AudioSettings): Sequence<List<AudioCandidate>> =
        profile.wordSources().withIndex().asSequence()
            .filter { it.value.type == AudioSourceType.OFFLINE_COLLECTION }
            .map { (index, source) -> matches(index, source, term, reading, language, profile.offlineSubSources) }

    private fun speechOf(index: Int, source: AudioSource, language: Language) =
        AudioCandidate("$index:0", index, source, "", language)

    private fun materialize(candidate: AudioCandidate): AudioClip? = try {
        candidate.offline?.let(read)
    } catch (_: IOException) {
        null
    }
}
