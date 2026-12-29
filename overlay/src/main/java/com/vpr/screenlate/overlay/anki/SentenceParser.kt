package com.vpr.screenlate.overlay.anki

import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.overlay.sentence.FoundWord
import com.vpr.screenlate.overlay.sentence.walkSentence
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

@Serializable
internal data class SentencePart(val text: String, val expression: String? = null, val reading: String? = null)

/**
 * Longest dictionary matches for a note's sentence, all in its captured language, with the text no dictionary knows
 * between them ([walkSentence]).
 */
internal suspend fun parseSentence(
    sentence: String,
    language: Language,
    lookup: suspend (String, Language) -> LookupResult?,
): List<SentencePart> = walkSentence(sentence, language.support) { offset ->
    val result = try {
        lookup(sentence.substring(offset), language)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
    result?.takeIf { it.matched.isNotEmpty() && sentence.startsWith(it.matched, offset) }
        ?.let { FoundWord(it.matched.length, it.term) }
}.map { (text, term) -> SentencePart(text, term?.expression, term?.reading) }
