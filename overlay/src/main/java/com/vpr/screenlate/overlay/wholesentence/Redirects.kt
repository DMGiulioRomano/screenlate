package com.vpr.screenlate.overlay.wholesentence

import com.vpr.screenlate.core.common.language.LanguageSupport
import com.vpr.screenlate.core.common.language.MappedText
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.model.TermEntry
import java.text.Normalizer

/**
 * Whether a row of a dictionary led from the text to this entry. Wiktionary has such rows for common words, to old,
 * dialectal and wrong spellings of other ones (在 → 再, 也 → 猶), and a lookup gives what every dictionary says about the
 * other word. A row between the two scripts is none: such an entry has the text's own spelling and no steps.
 */
internal val LookupResult.isRedirect: Boolean get() = trace.isNotEmpty()

/** The entries of the word itself, or those it redirects to where no dictionary has one. */
internal fun List<LookupResult>.ownFirst(): List<LookupResult> = filterNot { it.isRedirect }.ifEmpty { this }

/**
 * Tells a word written in another way (部份 for 部分, 精采 for 精彩) from two words that a redirect takes for another one:
 * 河里 "in the river" for 合理 "reasonable", 抓鱼 "to catch fish" for its Hokkien 掠魚.
 */
internal class OtherSpelling(private val support: LanguageSupport) {
    /**
     * Whether [text] is [word] written otherwise: they share a character, in the same place, and [text] can be read
     * like [word].
     *
     * @param readings of the character of [text] that begins at an index, none where they are not known.
     */
    fun isOf(text: String, word: TermEntry, readings: (Int) -> List<String>): Boolean {
        val written = characters(text)
        val other = characters(word.expression)
        if (written.size != other.size || written.indices.none { written[it].second == other[it].second }) return false
        val sounds = written.map { (index, _) -> readings(index).map(::sound) }
        return sounds.any { it.isEmpty() } || isRead(sound(word.reading), sounds)
    }

    /** The characters of [text] with where they begin, in one script and without commas. */
    private fun characters(text: String): List<Pair<Int, String>> {
        val converted = support.inScript(MappedText.identity(text), support.scriptTags.first()).firstOrNull()?.text
        val shown = converted?.takeIf { it.length == text.length } ?: text
        return text.indices
            .filter { !text[it].isLowSurrogate() && ChineseText.isWordCharacter(text.codePointAt(it)) }
            .map { it to String(Character.toChars(shown.codePointAt(it))) }
    }

    /** Whether [reading] is one of the readings of each character in turn, with their tone or without it. */
    private fun isRead(reading: String, characters: List<List<String>>): Boolean = reading.length in characters.fold(setOf(0)) { ends, sounds ->
        ends.flatMapTo(HashSet()) { from ->
            sounds.flatMap { listOf(it, it.withoutTones()) }.filter { reading.startsWith(it, from) }.map { from + it.length }
        }
    }

    private fun sound(reading: String): String = support.normalizeReading(support.displayReading(reading)).filter { it.isLetter() }

    private fun String.withoutTones(): String =
        Normalizer.normalize(Normalizer.normalize(this, Normalizer.Form.NFD).filter { it !in TONE_MARKS }, Normalizer.Form.NFC)
}
