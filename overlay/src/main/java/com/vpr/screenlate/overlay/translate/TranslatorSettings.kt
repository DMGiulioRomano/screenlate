package com.vpr.screenlate.overlay.translate

import android.content.res.Resources
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.vpr.screenlate.core.common.settings.cached
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The languages a sentence can be translated into. [code] is Offline Translator's name for it. */
enum class TranslationTarget(val code: String) {
    ITALIAN("it"),
    ENGLISH("en"),
    ;

    companion object {
        fun of(code: String?): TranslationTarget? = entries.firstOrNull { it.code == code }

        /** Before the user chooses: Italian on a phone in Italian, English on any other. */
        fun forPhone(language: String?): TranslationTarget = if (language == ITALIAN.code) ITALIAN else ENGLISH
    }
}

/** @property enabled whether sentences may be translated at all. */
data class TranslatorChoice(val enabled: Boolean = true, val target: TranslationTarget)

/** The "Sentence translation" settings. */
@Singleton
class TranslatorSettings internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val phoneLanguage: () -> String?,
) {
    // The system's resources, not the app's: the app can be in another language than the phone.
    @Inject
    constructor(dataStore: DataStore<Preferences>) :
        this(dataStore, { Resources.getSystem().configuration.locales.get(0)?.language })

    private fun read(prefs: Preferences) = TranslatorChoice(
        enabled = prefs[ENABLED] ?: true,
        // A restored backup may name a language this version does not have.
        target = TranslationTarget.of(prefs[TARGET]) ?: TranslationTarget.forPhone(phoneLanguage()),
    )

    val choice: Flow<TranslatorChoice> = dataStore.data.map(::read).distinctUntilChanged()

    /** The choice as last read, for a screen's first frame; null before the first read. */
    fun cachedChoice(): TranslatorChoice? = dataStore.cached(::read)

    suspend fun setEnabled(enabled: Boolean) {
        dataStore.edit { it[ENABLED] = enabled }
    }

    suspend fun setTarget(target: TranslationTarget) {
        dataStore.edit { it[TARGET] = target.code }
    }

    companion object {
        /** Starts every key of these settings. The original's `translation_` keys are erased at start, see RemovedSettings. */
        const val KEY_PREFIX = "translator_"

        private val ENABLED = booleanPreferencesKey("${KEY_PREFIX}enabled")
        private val TARGET = stringPreferencesKey("${KEY_PREFIX}target")
    }
}
