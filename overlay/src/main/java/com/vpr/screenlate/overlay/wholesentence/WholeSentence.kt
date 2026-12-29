package com.vpr.screenlate.overlay.wholesentence

import kotlinx.serialization.Serializable

/**
 * A sentence as the whole-sentence view shows it.
 *
 * @property sections the sentence from its start; the last ones are missing while it is still being read.
 * @property byLength the words are the longest ones, as no dictionary says how frequent they are.
 */
@Serializable
internal data class WholeSentence(val sections: List<SentenceSection> = emptyList(), val byLength: Boolean = false)

/** A part of the sentence with its likely division into words, and others worth showing after it. */
@Serializable
internal data class SentenceSection(val divisions: List<List<SentenceWord>>)

/**
 * A word of the sentence, or the text between two words, which has a [text] alone.
 *
 * @property expression the word as the dictionary spells it; null for text without a word.
 * @property meaning its first meaning in the first dictionary that has it.
 * @property label set only where the dictionary marks the word as such an expression.
 * @property words the single words of an expression with a [label].
 * @property unknown Chinese text no dictionary has.
 */
@Serializable
internal data class SentenceWord(
    val text: String,
    val expression: String? = null,
    val reading: String? = null,
    val meaning: String = "",
    val label: ExpressionLabel? = null,
    val words: List<SentenceWord> = emptyList(),
    val unknown: Boolean = false,
)
