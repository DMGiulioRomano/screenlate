package com.vpr.screenlate.dictionaries

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.vpr.screenlate.core.anki.note.FieldTemplate
import com.vpr.screenlate.core.anki.settings.AnkiSettingsRepository
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.preferenceKey
import com.vpr.screenlate.dictionary.api.imports.DictionaryTitleSettings
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the settings that name a dictionary by its title when a new version changes that title: the sections folded in
 * the popup, the per-dictionary markers of the Anki fields and the selectors of the popup's own CSS.
 */
@Singleton
class RenamedDictionarySettings @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) : DictionaryTitleSettings {
    override suspend fun renamed(old: String, new: String) {
        dataStore.edit { renameDictionary(it, old, new) }
    }
}

internal fun renameDictionary(prefs: MutablePreferences, old: String, new: String) {
    if (old == new) return
    val folded = prefs[COLLAPSED].orEmpty()
    if (old in folded) prefs[COLLAPSED] = folded - old + new
    for (language in Language.entries) {
        val anki = stringPreferencesKey(language.preferenceKey(AnkiSettingsRepository.KEY))
        prefs[anki]?.let { stored -> renameMarkers(stored, old, new).takeIf { it != stored }?.let { prefs[anki] = it } }
        val css = stringPreferencesKey(language.preferenceKey(CUSTOM_CSS))
        prefs[css]?.let { stored ->
            val renamed = stored.replace("\"$old\"", "\"$new\"").replace("'$old'", "'$new'")
            if (renamed != stored) prefs[css] = renamed
        }
    }
}

/** [text] with the markers of the dictionary [old] (`{single-glossary-<title>}` and the like) naming [new] instead. */
internal fun renameMarkers(text: String, old: String, new: String): String {
    val from = FieldTemplate.kebab(old)
    val to = FieldTemplate.kebab(new)
    if (from.isEmpty() || to.isEmpty() || from == to) return text
    val prefixes = listOf(FieldTemplate.SINGLE_GLOSSARY_PREFIX, FieldTemplate.SINGLE_FREQUENCY_NUMBER_PREFIX, FieldTemplate.SINGLE_FREQUENCY_PREFIX)
    // The rest of the name, up to the brace, is a variant such as `-brief`; anything else is another dictionary.
    val marker = Regex("\\{(${prefixes.joinToString("|")})${Regex.escape(from)}(-brief|-no-dictionary|-plain|-plain-no-dictionary)?\\}")
    return marker.replace(text) { "{${it.groupValues[1]}$to${it.groupValues[2]}}" }
}

private val COLLAPSED = stringSetPreferencesKey("popup_collapsed_dictionaries")
private const val CUSTOM_CSS = "popup_custom_css"

@Module
@InstallIn(SingletonComponent::class)
internal abstract class RenamedDictionarySettingsModule {
    @Binds
    abstract fun bindTitleSettings(settings: RenamedDictionarySettings): DictionaryTitleSettings
}
