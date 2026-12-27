package com.vpr.screenlate.overlay.translate

import android.content.Context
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Translates the sentence around a word, for the popup's translate button and for `{sentence-translation}` in Anki
 * notes.
 *
 * The app has no translator yet: with [NoSentenceTranslation] the button is hidden and the marker stays empty. One that
 * works on the phone is to take its place (fork/PIANO.md, step 4); none may send the sentence off the phone or log it.
 */
interface SentenceTranslation {
    /** Whether there is a translator to ask: the popup shows its translate button only then. */
    val available: Flow<Boolean>

    /** Translates [sentence], which is written in [language]. */
    suspend fun translate(sentence: String, language: Language): TranslationResult
}

sealed interface TranslationResult {
    /** @param source what translated the sentence, shown under the translation. */
    data class Success(val text: String, val source: String) : TranslationResult

    /** @param message why there is no translation, in the app's language; null when there is nothing to add. */
    data class Failure(val message: String? = null) : TranslationResult
}

/** Stands in while the app has no translator. */
class NoSentenceTranslation @Inject constructor() : SentenceTranslation {
    override val available: Flow<Boolean> = flowOf(false)

    override suspend fun translate(sentence: String, language: Language): TranslationResult = TranslationResult.Failure()
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class SentenceTranslationModule {
    @Binds abstract fun bindTranslation(none: NoSentenceTranslation): SentenceTranslation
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
            ?: if (available.first()) (translate(sentence, language) as? TranslationResult.Success)?.text else null
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Log.w(TAG, "Translation for a note failed", e.redacted())
    null
}

/** What the popup's translation block shows: `{text, service, sentence}` or `{error}`. */
suspend fun SentenceTranslation.forPopup(context: Context, sentence: String?, language: Language): JsonObject {
    if (sentence.isNullOrBlank()) return errorAnswer(context.getString(R.string.translation_no_sentence))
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
            put("service", result.source)
            put("sentence", sentence)
        }
        is TranslationResult.Failure -> errorAnswer(result.message ?: context.getString(R.string.translation_failed_other))
    }
}

private fun errorAnswer(text: String): JsonObject = buildJsonObject { put("error", text) }

private const val TAG = "SentenceTranslation"
