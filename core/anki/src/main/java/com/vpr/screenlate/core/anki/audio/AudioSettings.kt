package com.vpr.screenlate.core.anki.audio

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.cached
import com.vpr.screenlate.core.common.settings.preferenceKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Where word audio comes from; nothing is asked over a network. */
enum class AudioSourceType {
    /** The system's text-to-speech; played only, never put into notes. */
    TEXT_TO_SPEECH,

    /** Recordings from language-matched collections installed on this device. */
    OFFLINE_COLLECTION,
}

@Serializable
data class AudioSource(
    val type: AudioSourceType,
    val collectionId: String = "",
    val subSource: String = "",
    val enabled: Boolean = true,
) {
    /** Whether this source targets a specific installed offline collection (and optionally a sub-source). */
    val isSpecificOffline: Boolean
        get() = type == AudioSourceType.OFFLINE_COLLECTION && collectionId.isNotEmpty()

    // Named here: the serialization plugin puts the serializer in it, which the settings decoding looks up.
    companion object
}

/**
 * Audio sources in priority order. Each language has its own sources and regions; [autoPlay] and
 * [volume] are shared by every language.
 *
 * @property volume playback volume in percent.
 * @property regions ids of the language's regions (`AudioRegion`) in the order the popup shows transcriptions; empty
 *   for the default order.
 */
@Serializable
data class AudioSettings(
    val sources: List<AudioSource> = defaultSources(),
    val autoPlay: Boolean = false,
    val volume: Int = 100,
    val regions: List<String> = emptyList(),
    val offlineSubSources: List<String> = emptyList(),
) {
    fun wordSources(): List<AudioSource> = sources.filter { it.type != AudioSourceType.OFFLINE_COLLECTION || it.enabled }

    companion object {
        /** The system's voice; the installed collections come before it ([reconcileOfflineSources]). */
        fun defaultSources(): List<AudioSource> = listOf(AudioSource(AudioSourceType.TEXT_TO_SPEECH))

        /**
         * Reconciles [sources] with the currently installed offline collections for [language]:
         * - Removes entries for uninstalled collections or removed sub-sources.
         * - Preserves the exact position and [AudioSource.enabled] flag of existing `(collectionId, subSource)` items.
         * - Expands a legacy single `AudioSource(OFFLINE_COLLECTION)` in place (honoring [legacySubSourceOrder]).
         * - Appends newly added sub-sources of a replaced pack right after that pack's last entry, and inserts brand-new
         *   packs at the top (or at the legacy wildcard position).
         */
        fun reconcileOfflineSources(
            sources: List<AudioSource>,
            language: Language,
            packs: List<InstalledOfflineAudio>,
            legacySubSourceOrder: List<String> = emptyList(),
        ): List<AudioSource> {
            val languagePacks = packs.filter { it.collection.language == language }
            if (languagePacks.isEmpty()) {
                return sources.filterNot { it.type == AudioSourceType.OFFLINE_COLLECTION }
            }
            val expectedByPack = linkedMapOf<String, List<AudioSource>>()
            val validKeys = mutableSetOf<Pair<String, String>>()
            for (installed in languagePacks) {
                val pack = installed.collection
                val rawSubSources = pack.sources.filter(String::isNotBlank).distinct()
                val ordered = if (rawSubSources.isEmpty()) {
                    listOf("")
                } else {
                    OfflineAudioOrdering.orderedSubSources(rawSubSources, legacySubSourceOrder)
                }
                val entries = ordered.map { sub ->
                    validKeys.add(pack.id to sub)
                    AudioSource(
                        type = AudioSourceType.OFFLINE_COLLECTION,
                        collectionId = pack.id,
                        subSource = sub,
                        enabled = true,
                    )
                }
                expectedByPack[pack.id] = entries
            }

            val result = mutableListOf<AudioSource>()
            val emitted = mutableSetOf<Pair<String, String>>()
            var legacyInsertIndex: Int? = null
            var legacyEnabled = true

            for (source in sources) {
                if (source.type != AudioSourceType.OFFLINE_COLLECTION) {
                    result.add(source)
                    continue
                }
                if (source.collectionId.isEmpty()) {
                    if (legacyInsertIndex == null) {
                        legacyInsertIndex = result.size
                        legacyEnabled = source.enabled
                    }
                    continue
                }
                val key = source.collectionId to source.subSource
                if (key in validKeys) {
                    if (emitted.add(key)) {
                        result.add(source)
                    }
                } else if (source.subSource.isEmpty() && source.collectionId in expectedByPack) {
                    // Legacy pack entry whose sub-sources were just backfilled: expand in place.
                    for (entry in expectedByPack[source.collectionId].orEmpty()) {
                        if (emitted.add(entry.collectionId to entry.subSource)) {
                            result.add(entry.copy(enabled = source.enabled))
                        }
                    }
                }
            }

            // Insert any unemitted sub-sources of packs that already have entries right after that pack's last entry.
            val brandNew = mutableListOf<AudioSource>()
            for ((packId, entries) in expectedByPack) {
                val missing = entries.filter { (it.collectionId to it.subSource) !in emitted }
                if (missing.isEmpty()) continue
                val lastIdx = result.indexOfLast {
                    it.type == AudioSourceType.OFFLINE_COLLECTION && it.collectionId == packId
                }
                if (lastIdx >= 0) {
                    result.addAll(lastIdx + 1, missing)
                    missing.forEach { emitted.add(it.collectionId to it.subSource) }
                } else {
                    brandNew.addAll(missing.map { it.copy(enabled = if (legacyInsertIndex != null) legacyEnabled else true) })
                }
            }
            if (brandNew.isNotEmpty()) {
                val insertAt = legacyInsertIndex?.coerceIn(0, result.size) ?: 0
                result.addAll(insertAt, brandNew)
            }
            return result
        }
    }
}

/**
 * Audio settings per language. Japanese keeps the keys it had before languages were added; another language keeps
 * its sources under its own key, while [AudioSettings.autoPlay] and [AudioSettings.volume] stay under Japanese's.
 */
@Singleton
class AudioSettingsRepository private constructor(
    private val dataStore: DataStore<Preferences>,
    private val installed: Flow<List<InstalledOfflineAudio>>,
    private val installedNow: () -> List<InstalledOfflineAudio>,
    private val loadCollections: suspend () -> Unit,
) {
    @Inject
    constructor(dataStore: DataStore<Preferences>, collections: OfflineAudioCollections) :
        this(dataStore, collections.installed, { collections.installed.value }, { collections.ensureLoaded() })

    internal constructor(dataStore: DataStore<Preferences>) :
        this(dataStore, kotlinx.coroutines.flow.flowOf(emptyList()), { emptyList() }, {})

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    fun settings(language: Language): Flow<AudioSettings> =
        combine(dataStore.data, installed) { prefs, packs -> read(prefs, language).withCollections(language, packs) }
            .onStart { loadCollections() }

    /** The settings as last read, for a screen's first frame; null before the first read. */
    fun cachedSettings(language: Language): AudioSettings? = dataStore.cached { read(it, language).withCollections(language, installedNow()) }

    suspend fun current(language: Language): AudioSettings = settings(language).first()

    /** The volume every language plays at, in percent. */
    suspend fun volume(): Int = dataStore.data.map { read(it, Language.JAPANESE).volume }.first()

    /** Reads and writes in one step, so quick successive changes do not overwrite each other. */
    suspend fun update(language: Language, transform: (AudioSettings) -> AudioSettings) {
        loadCollections()
        dataStore.edit { prefs ->
            val updated = transform(read(prefs, language).withCollections(language, installedNow()))
            if (language == Language.JAPANESE) {
                prefs[KEY] = json.encodeToString(updated)
            } else {
                val shared = readOwn(prefs, Language.JAPANESE)
                if (updated.autoPlay != shared.autoPlay || updated.volume != shared.volume) {
                    prefs[KEY] = json.encodeToString(shared.copy(autoPlay = updated.autoPlay, volume = updated.volume))
                }
                prefs[stringPreferencesKey(language.preferenceKey(KEY.name))] =
                    json.encodeToString(updated.copy(autoPlay = false, volume = 100))
            }
        }
    }

    /** Puts [AudioSettings.autoPlay] and [AudioSettings.volume] back to their defaults; every language's sources stay. */
    suspend fun resetShared() {
        dataStore.edit { prefs ->
            val stored = prefs[KEY]?.let(::decode) ?: return@edit
            val defaults = AudioSettings()
            prefs[KEY] = json.encodeToString(stored.copy(autoPlay = defaults.autoPlay, volume = defaults.volume))
        }
    }

    private fun AudioSettings.withCollections(language: Language, packs: List<InstalledOfflineAudio>): AudioSettings {
        val reconciled = AudioSettings.reconcileOfflineSources(sources, language, packs, offlineSubSources)
        return if (reconciled == sources) this else copy(sources = reconciled)
    }

    private fun read(prefs: Preferences, language: Language): AudioSettings {
        val shared = readOwn(prefs, Language.JAPANESE)
        if (language == Language.JAPANESE) return shared
        return readOwn(prefs, language).copy(autoPlay = shared.autoPlay, volume = shared.volume)
    }

    /** What [language]'s own key holds; for languages other than Japanese only the sources and regions count. */
    private fun readOwn(prefs: Preferences, language: Language): AudioSettings {
        if (language != Language.JAPANESE) {
            return prefs[stringPreferencesKey(language.preferenceKey(KEY.name))]?.let(::decode)
                ?: AudioSettings()
        }
        return prefs[KEY]?.let(::decode) ?: AudioSettings()
    }

    /**
     * Sources of a type this version does not know are left out, not the whole list: those of a newer version, and the
     * online ones that settings and backups from before the app stopped using the network still hold. With none left
     * the list is as if it was never set.
     */
    private fun decode(raw: String): AudioSettings? = runCatching {
        val stored = json.parseToJsonElement(raw).jsonObject
        val listed = stored["sources"]?.jsonArray
        val sources = listed?.filter { source ->
            runCatching { json.decodeFromJsonElement<AudioSource>(source) }.isSuccess
        }
        if (!listed.isNullOrEmpty() && sources.isNullOrEmpty()) {
            return@runCatching json.decodeFromJsonElement<AudioSettings>(JsonObject(stored - "sources"))
        }
        json.decodeFromJsonElement<AudioSettings>(
            if (sources == null) stored else JsonObject(stored + ("sources" to JsonArray(sources))),
        )
    }.getOrNull()

    private companion object {
        val KEY = stringPreferencesKey("audio_settings")
    }
}

/**
 * The values of Japanese's audio key that every language shares ([AudioSettings.autoPlay], [AudioSettings.volume]), for
 * a backup that leaves Japanese out. A value missing from the stored JSON is the default.
 */
object SharedAudioSettings {
    private val names = setOf("autoPlay", "volume")

    /** Japanese's stored settings [raw] with only the shared values. */
    fun only(raw: String): String = runCatching {
        JsonObject(Json.parseToJsonElement(raw).jsonObject.filterKeys { it in names }).toString()
    }.getOrDefault("{}")

    /** Japanese's stored settings [own] (null when not set) with the shared values of [from]. */
    fun with(own: String?, from: String): String = runCatching {
        val kept = own?.let { Json.parseToJsonElement(it).jsonObject.filterKeys { name -> name !in names } }.orEmpty()
        JsonObject(kept + Json.parseToJsonElement(from).jsonObject.filterKeys { it in names }).toString()
    }.getOrElse { own ?: only(from) }
}
