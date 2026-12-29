package com.vpr.screenlate.overlay.wholesentence

/** Characters of a Chinese sentence. */
internal object ChineseText {
    const val COMMA = '，'
    private const val SPACES = " \u3000"
    private const val HALVES_PARTED_BY = "$SPACES,"
    private const val MIN_SET_APART = 3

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

    /** Where words of up to [length] characters that the one at [at] is in can begin: no word goes over punctuation. */
    fun earliestStart(text: String, at: Int, length: Int): Int {
        var start = at
        repeat(length - 1) {
            if (start == 0 || !isWordCharacter(text.codePointBefore(start))) return start
            start -= Character.charCount(text.codePointBefore(start))
        }
        return start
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

    /**
     * [text] for a translator, which takes no notice of spaces: a comma in place of those between two Chinese
     * characters, since subtitles part a sentence with them. Letters set apart (每 个 字 都 分 开) are one piece.
     */
    fun withPausesWritten(text: String): String {
        val runs = runs(text)
        return buildString(text.length) {
            for ((index, run) in runs.withIndex()) {
                val (part, isHan) = run
                val between = !isHan && index > 0 && index < runs.lastIndex && part.all { it in SPACES }
                append(if (!between) part else if (isInsideSetApart(runs, index)) "" else COMMA)
            }
        }
    }

    /**
     * Whether the space at [index] of [runs] is one of those that set letters apart: three or more single characters
     * in a row, and not one said again and again (不 不 不).
     */
    private fun isInsideSetApart(runs: List<Pair<String, Boolean>>, index: Int): Boolean {
        fun isLetter(at: Int) = runs.getOrNull(at)?.let { (part, _) -> part.codePointCount(0, part.length) == 1 } == true
        fun isSpace(at: Int) = runs.getOrNull(at)?.let { (part, isHan) -> !isHan && part.all { it in SPACES } } == true
        if (!isLetter(index - 1) || !isLetter(index + 1)) return false
        var first = index - 1
        while (isSpace(first - 1) && isLetter(first - 2)) first -= 2
        var last = index + 1
        while (isSpace(last + 1) && isLetter(last + 2)) last += 2
        val letters = (first..last step 2).map { runs[it].first }
        return letters.size >= MIN_SET_APART && letters.distinct().size > 1
    }
}
