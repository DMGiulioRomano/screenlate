package com.vpr.screenlate.overlay.sentence

import com.vpr.screenlate.core.common.language.LanguageSupport
import com.vpr.screenlate.core.common.language.SearchResolution

/** A word at a place of a sentence: the [length] of its text there, and what was found for it. */
internal class FoundWord<out T>(val length: Int, val value: T)

/** A stretch of a sentence: a word with its [value], or the text between two words (null). */
internal data class SentenceStretch<out T>(val text: String, val value: T?)

/**
 * [sentence] from its start to its end as the words [wordAt] gives at each place it asks for, and the text between
 * them. Text without a word is passed over a character at a time, or a word at a time in a language looked up by words,
 * so a match never starts inside a word (happy in unhappy).
 */
internal inline fun <T : Any> walkSentence(
    sentence: String,
    support: LanguageSupport,
    wordAt: (offset: Int) -> FoundWord<T>?,
): List<SentenceStretch<T>> {
    val stretches = mutableListOf<SentenceStretch<T>>()
    var offset = 0
    while (offset < sentence.length) {
        val word = wordAt(offset)
        val end = if (word != null) offset + word.length else unmatchedEnd(sentence, offset, support)
        val text = sentence.substring(offset, end)
        val last = stretches.lastOrNull()
        if (word == null && last != null && last.value == null) {
            stretches[stretches.lastIndex] = last.copy(text = last.text + text)
        } else {
            stretches += SentenceStretch(text, word?.value)
        }
        offset = end
    }
    return stretches
}

/**
 * The end of the unmatched text at [offset]: the next code point, or the rest of the word by the language's rules
 * ([LanguageSupport.wordStartOffset]), with the apostrophes and hyphens inside it (aujourd'hui, well-known).
 */
internal fun unmatchedEnd(sentence: String, offset: Int, support: LanguageSupport): Int {
    var end = sentence.offsetByCodePoints(offset, 1)
    if (support.searchResolution != SearchResolution.WORD) return end
    // Whether the code point at [at] belongs to the word that starts at [offset].
    fun continues(at: Int): Boolean {
        if (at >= sentence.length) return false
        val aimed = sentence.substring(at, sentence.offsetByCodePoints(at, 1))
        return support.wordStartOffset(sentence.substring(offset, at), aimed) == sentence.codePointCount(offset, at)
    }
    while (end < sentence.length) {
        val next = sentence.offsetByCodePoints(end, 1)
        end = when {
            continues(end) -> next
            continues(next) -> sentence.offsetByCodePoints(next, 1)
            else -> break
        }
    }
    return end
}
