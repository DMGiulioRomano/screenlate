package com.vpr.screenlate.core.ocr.model

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.preferenceKey
import com.vpr.screenlate.core.ocr.paddle.PaddleOcrEngine
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * A model a language may read with: one of the language's catalog entries.
 *
 * @property id the model's id in [OcrModelStore].
 * @property engine the [ModelOcrEngine] that reads it.
 * @property requires models it reads only together with, such as a text detector.
 * @property recommended the model the language reads with unless the user chose another.
 */
data class LanguageModel(
    val id: String,
    val engine: String,
    val requires: List<String> = emptyList(),
    val recommended: Boolean = false,
)

/** The models each language may read with, in the catalog's order; the app takes them from the download catalog. */
fun interface LanguageModels {
    fun of(language: Language): List<LanguageModel>
}

/** The on-device model the user chose per language, a [LanguageModel.id]; none means the default. */
@Singleton
class OcrModelChoices @Inject constructor(private val dataStore: DataStore<Preferences>) {
    fun chosen(language: Language): Flow<String?> = dataStore.data.map { it[key(language)] }.distinctUntilChanged()

    /** The choice of every language that has one. */
    val all: Flow<Map<Language, String>> = dataStore.data.map { preferences ->
        Language.entries.mapNotNull { language -> preferences[key(language)]?.let { language to it } }.toMap()
    }.distinctUntilChanged()

    suspend fun choose(language: Language, id: String) {
        dataStore.edit { it[key(language)] = id }
    }

    companion object {
        /**
         * ML Kit's bundled model, which this app no longer has. Choices made before it went and photos it recognized
         * still name it: such a language reads with its default model, and such a photo opens but cannot be retried.
         */
        const val ML_KIT = "mlkit"

        /** The preference name; another language than Japanese adds its code ([preferenceKey]). */
        const val KEY = "ocr_model"

        private fun key(language: Language) = stringPreferencesKey(language.preferenceKey(KEY))
    }
}

/**
 * How early a model comes among those a language could read with while the user has chosen none; the lowest is the
 * default, the first listed of equal ones: a [recommended] PaddleOCR model, another recommended one, any PaddleOCR
 * model, the rest. The rule stands here because the catalog, which only recommends, may be downloaded anew.
 */
fun defaultModelRank(recommended: Boolean, engine: String?): Int =
    (if (recommended) 0 else 2) + (if (engine == PaddleOcrEngine.ID) 0 else 1)

/**
 * What reads a language on the device: [chosen] when it can, else the default of the listed models that can
 * ([defaultModelRank]). A model can read when [usable] says so (it and the models it requires are installed and its
 * engine is in the app). Null when nothing can.
 */
fun selectDeviceModel(
    chosen: String?,
    listed: List<LanguageModel>,
    usable: (LanguageModel) -> Boolean,
): LanguageModel? {
    val candidates = listed.filter(usable)
    return candidates.firstOrNull { it.id == chosen }
        ?: candidates.minByOrNull { defaultModelRank(it.recommended, it.engine) }
}
