package com.vpr.screenlate.core.common.language

/**
 * Tells the lines of a Chinese text from those of its translation, which subtitles have above or below it in a similar
 * size, so that recognition takes both for one paragraph.
 *
 * A line of another script is another text, unless it is a name inside the sentence, with Chinese on both sides
 * (我昨天买了一台 / iPhone 15 Pro / 然后就后悔了). Above or below all the Chinese lines even a single word is another text:
 * there it is far more often a translation (谢谢 / Thanks) than the end of the sentence. Lines of digits and punctuation
 * alone go with the line before them.
 */
internal object BilingualLines {
    /** The indexes of [lines] where the other text begins or the Chinese one goes on; empty where all are one text. */
    fun starts(lines: List<String>): List<Int> {
        if (lines.none(::hasHan)) return emptyList()
        val chinese = lines.indices.map { index ->
            val line = lines[index]
            if (hasHan(line)) true else if (line.codePoints().noneMatch(Character::isLetter)) null else isInside(lines, index)
        }
        var current = chinese.firstNotNullOf { it }
        return lines.indices.filter { index ->
            val before = current
            current = chinese[index] ?: before
            current != before
        }
    }

    /** Whether the lines without Chinese around [index] are a name between two Chinese lines. */
    private fun isInside(lines: List<String>, index: Int): Boolean {
        val before = (index downTo 0).firstOrNull { hasHan(lines[it]) } ?: return false
        val after = (index until lines.size).firstOrNull { hasHan(lines[it]) } ?: return false
        return isName(lines.subList(before + 1, after).joinToString(" "))
    }

    /**
     * Whether [text] is one word (km), or a few that are written as names are: Leonardo da Vinci, iPhone 15 Pro. A
     * sentence has words in lower case (How are you), a full stop, or is all in capitals (WHAT ARE YOU DOING).
     */
    private fun isName(text: String): Boolean {
        val words = text.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty() || words.any { it.last() in SENTENCE_MARKS }) return false
        if (words.size == 1) return true
        return words.size <= MAX_NAME_WORDS &&
            words.all { word -> word in NAME_PARTICLES || word.any { it.isUpperCase() || it.isDigit() } } &&
            words.count { word -> word.length > 1 && word.all(Char::isUpperCase) } <= MAX_CAPITALS
    }

    private fun hasHan(text: String): Boolean = text.codePoints().anyMatch { Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN }

    private const val SENTENCE_MARKS = ".,;:!?…。，；：！？"
    private const val MAX_NAME_WORDS = 4

    /** Words all in capitals that a name has (BMW M GmbH, NBA TV). */
    private const val MAX_CAPITALS = 2
    private val NAME_PARTICLES = setOf("da", "de", "del", "della", "der", "di", "du", "la", "le", "of", "the", "van", "von", "and", "&")
}
