package com.vpr.screenlate.overlay.wholesentence

/** Characters of a Chinese sentence. */
internal object ChineseText {
    const val COMMA = '，'
    private const val HALVES_PARTED_BY = " \u3000,"

    /** Chinese characters, 〇 and their look-alikes among radicals. */
    fun isHan(codePoint: Int): Boolean = Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN

    fun hasHan(text: CharSequence): Boolean = (0 until text.length).any { isHan(Character.codePointAt(text, it)) }

    /** What words are made of: Chinese characters, other letters and digits (T恤). */
    fun isWordCharacter(codePoint: Int): Boolean = Character.isLetterOrDigit(codePoint) || isHan(codePoint)

    /** Whether a word can start at [offset]: not inside a Latin word or number, nor in one Chinese does not follow. */
    fun startsWord(text: String, offset: Int): Boolean {
        val codePoint = text.codePointAt(offset)
        if (isHan(codePoint)) return true
        if (!isWordCharacter(codePoint)) return false
        if (offset > 0 && text.codePointBefore(offset).let { isWordCharacter(it) && !isHan(it) }) return false
        var end = offset
        while (end < text.length && text.codePointAt(end).let { isWordCharacter(it) && !isHan(it) }) {
            end += Character.charCount(text.codePointAt(end))
        }
        return end < text.length && isHan(text.codePointAt(end))
    }

    /** The end of the clause that starts at [offset] and has Chinese characters only; null inside or without one. */
    fun clauseEnd(text: String, offset: Int): Int? {
        if (offset > 0 && isWordCharacter(text.codePointBefore(offset))) return null
        var end = offset
        while (end < text.length && isHan(text.codePointAt(end))) end += Character.charCount(text.codePointAt(end))
        val whole = end > offset && (end == text.length || !isWordCharacter(text.codePointAt(end)))
        return if (whole) end else null
    }

    /** [text] in runs of Chinese characters (true) and of anything else. */
    fun runs(text: String): List<Pair<String, Boolean>> {
        val runs = mutableListOf<Pair<String, Boolean>>()
        var start = 0
        var index = 0
        while (index < text.length) {
            val han = isHan(text.codePointAt(index))
            index += Character.charCount(text.codePointAt(index))
            if (index == text.length || isHan(text.codePointAt(index)) != han) {
                runs += text.substring(start, index) to han
                start = index
            }
        }
        return runs
    }

    /**
     * [text] as dictionaries write expressions of two halves (一石二鸟，一箭双雕): with a full-width comma between two
     * Chinese characters, for which subtitles have a space. Every character keeps its place.
     */
    fun withFullCommas(text: String): String = buildString(text.length) {
        for ((index, c) in text.withIndex()) {
            val between = c in HALVES_PARTED_BY && index > 0 && index + 1 < text.length &&
                isHan(text.codePointBefore(index)) && isHan(text.codePointAt(index + 1))
            append(if (between) COMMA else c)
        }
    }
}
