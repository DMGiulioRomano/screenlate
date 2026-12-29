package com.vpr.screenlate.overlay.translate

import android.content.Context
import androidx.annotation.StringRes
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.overlay.R
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Translates the sentence around a word, for the popup's translate button and for `{sentence-translation}` in Anki
 * notes.
 *
 * [OfflineSentenceTranslation] asks another app on the phone. Whatever does it, the sentence may not leave the phone
 * from here nor be logged, and what is shown always says that the translation is automatic.
 */
interface SentenceTranslation {
    /** Whether there is a translator to ask for sentences in [language]: the translate button is shown only then. */
    fun available(language: Language): Flow<Boolean>

    /** Translates [sentence], which is written in [language]. */
    suspend fun translate(sentence: String, language: Language): TranslationResult
}

sealed interface TranslationResult {
    /**
     * @param source what translated the sentence, shown with the translation.
     * @param lang the language tag of [text], which picks its fonts.
     */
    data class Success(val text: String, @param:StringRes val source: Int, val lang: String? = null) : TranslationResult

    /** @param message why there is no translation; null when there is nothing to add. */
    data class Failure(@param:StringRes val message: Int? = null) : TranslationResult
}

/** Stands in where there is no translator, as in tests. */
class NoSentenceTranslation @Inject constructor() : SentenceTranslation {
    override fun available(language: Language): Flow<Boolean> = flowOf(false)

    override suspend fun translate(sentence: String, language: Language): TranslationResult = TranslationResult.Failure()
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class SentenceTranslationModule {
    @Binds abstract fun bindTranslation(offline: OfflineSentenceTranslation): SentenceTranslation

    @Binds abstract fun bindTranslatorApp(installed: InstalledTranslatorApp): TranslatorApp
}

/** How long a note, once ready (after the crop editor), waits for its translation before going in without one. */
const val NOTE_TRANSLATION_WAIT_MS = 5_000L

/**
 * The value of `{sentence-translation}`: the translation the popup already showed ([session]), or a new one; null
 * leaves the field empty.
 */
suspend fun SentenceTranslation.forNote(sentence: String, language: Language, session: PopupTranslationSession): String? = try {
    when {
        sentence.isBlank() -> null
        else -> session.getTranslation(sentence)?.takeIf { it.isNotBlank() }
            ?: if (available(language).first()) (translate(sentence, language) as? TranslationResult.Success)?.text else null
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Log.w(TAG, "Translation for a note failed", e.redacted())
    null
}

/** What the popup's translation block shows: `{text, service, sentence, lang}` or `{error}`. */
suspend fun SentenceTranslation.forPopup(context: Context, sentence: String?, language: Language): JsonObject =
    forPopup(context::getString, sentence, language)

internal suspend fun SentenceTranslation.forPopup(
    string: (Int) -> String,
    sentence: String?,
    language: Language,
): JsonObject {
    if (sentence.isNullOrBlank()) return errorAnswer(string(R.string.translation_no_sentence))
    val result = try {
        translate(sentence, language)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Translation for the popup failed", e.redacted())
        TranslationResult.Failure()
    }
    return when (result) {
        is TranslationResult.Success -> buildJsonObject {
            put("text", result.text)
            put("service", string(result.source))
            put("sentence", sentence)
            result.lang?.let { put("lang", it) }
        }
        is TranslationResult.Failure -> errorAnswer(string(result.message ?: R.string.translation_failed_other))
    }
}

/**
 * Fills the translation block of a whole sentence through [show]: `{loading}` at once, then as [forPopup]. Without a
 * translator nothing is shown. Returns the translation, if there is one.
 */
internal suspend fun SentenceTranslation.forWholeSentence(
    string: (Int) -> String,
    sentence: String,
    language: Language,
    show: (JsonObject) -> Unit,
): String? {
    if (!available(language).first()) return null
    show(buildJsonObject { put("loading", true) })
    val answer = forPopup(string, sentence, language)
    show(answer)
    return (answer["text"] as? JsonPrimitive)?.contentOrNull
}

private fun errorAnswer(text: String): JsonObject = buildJsonObject { put("error", text) }

private const val TAG = "SentenceTranslation"
