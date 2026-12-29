package com.vpr.screenlate.overlay.wholesentence

import kotlin.math.ln

/** A dictionary word at a place of the text; [rank] is its place in a frequency list, null when it is not listed. */
internal data class PlacedWord(val start: Int, val end: Int, val rank: Int?)

/**
 * A stretch of the text and how it can be divided. Each of [divisions] is the places where its pieces begin and the
 * end of the last one; the first is the likely one, and the rest are worth showing as well.
 */
internal data class DividedStretch(val divisions: List<List<Int>>) {
    val start: Int get() = divisions.first().first()
    val end: Int get() = divisions.first().last()
}

/**
 * Divides text written without spaces into words. Every division has a cost, the sum of its words' costs, and a word
 * costs more the rarer it is, so 研究 + 生命 beats 研究生 + 命 although 研究生 is longer.
 */
internal object WordDivision {
    /**
     * The cheapest division of [text] into [words] and characters without a word, in stretches: one that can be
     * divided otherwise at little more cost stands alone, the text between those is one stretch.
     */
    fun divide(text: String, words: List<PlacedWord>): List<DividedStretch> {
        if (text.isEmpty()) return emptyList()
        val costs = Costs(text, words)
        val best = costs.best
        val chosen = best.zipWithNext().toSet()
        val others = words
            .filter { it.start to it.end !in chosen && costs.extra(it) <= MAX_EXTRA_COST }
            .sortedBy(costs::extra)
            .map(costs::through)
            .distinct()
        return stretches(best, others)
    }

    /** The cheapest division of [start]..[end] that does not take all of it as one word. */
    fun within(text: String, words: List<PlacedWord>, start: Int, end: Int): List<Int> {
        val inner = words.filter { it.start >= start && it.end <= end && it.end - it.start < end - start }
            .map { PlacedWord(it.start - start, it.end - start, it.rank) }
        return Costs(text.substring(start, end), inner).best.map { it + start }
    }

    /**
     * [others] are divisions of the parts of the text where they differ from [best]. Those that overlap are shown as
     * divisions of one stretch, each filled up with the words of [best].
     */
    private fun stretches(best: List<Int>, others: List<List<Int>>): List<DividedStretch> {
        val doubtful = mutableListOf<MutableList<List<Int>>>()
        for (other in others.sortedBy { it.first() }) {
            val last = doubtful.lastOrNull()
            if (last != null && other.first() < last.maxOf { it.last() }) last += other else doubtful += mutableListOf(other)
        }
        val order = others.withIndex().associate { (index, other) -> other to index }
        val result = mutableListOf<DividedStretch>()
        var from = 0
        for (group in doubtful) {
            val start = group.minOf { it.first() }
            val end = group.maxOf { it.last() }
            if (start > from) result += DividedStretch(listOf(best.between(from, start)))
            val divisions = group.sortedBy(order::getValue).take(MAX_OTHERS)
                .map { best.between(start, it.first()).dropLast(1) + it + best.between(it.last(), end).drop(1) }
            result += DividedStretch(listOf(best.between(start, end)) + divisions)
            from = end
        }
        if (from < best.last()) result += DividedStretch(listOf(best.between(from, best.last())))
        return result
    }

    private fun List<Int>.between(start: Int, end: Int): List<Int> = filter { it in start..end }

    /** The cheapest way to every place of the text from its start and from its end. */
    private class Costs(private val text: String, words: List<PlacedWord>) {
        private val alone = charactersAlone(words)
        private val steps = words + alone
        private val fromStart = DoubleArray(text.length + 1) { Double.MAX_VALUE }
        private val before = IntArray(text.length + 1)
        private val toEnd = DoubleArray(text.length + 1) { Double.MAX_VALUE }
        private val after = IntArray(text.length + 1)

        init {
            fromStart[0] = 0.0
            for (step in steps.sortedBy { it.start }) {
                val cost = fromStart[step.start] + cost(step)
                if (cost < fromStart[step.end]) {
                    fromStart[step.end] = cost
                    before[step.end] = step.start
                }
            }
            toEnd[text.length] = 0.0
            for (step in steps.sortedByDescending { it.end }) {
                val cost = toEnd[step.end] + cost(step)
                if (cost < toEnd[step.start]) {
                    toEnd[step.start] = cost
                    after[step.start] = step.end
                }
            }
        }

        val best: List<Int> = start(text.length) + text.length

        /** What the cheapest division with [word] in it costs more than [best]. */
        fun extra(word: PlacedWord): Double = fromStart[word.start] + cost(word) + toEnd[word.end] - fromStart[text.length]

        /** That division, between the nearest places around [word] where [best] begins a word too. */
        fun through(word: PlacedWord): List<Int> {
            val other = start(word.start) + word.start + end(word.end)
            val common = best.toSet().intersect(other.toSet())
            val from = common.filter { it <= word.start }.max()
            val to = common.filter { it >= word.end }.min()
            return other.filter { it in from..to }
        }

        /** The places on the cheapest way to [place], without it. */
        private fun start(place: Int): List<Int> = generateSequence(place) { if (it > 0) before[it] else null }.drop(1).toList().reversed()

        /** The places on the cheapest way from [place] to the end, with it. */
        private fun end(place: Int): List<Int> = generateSequence(place) { if (it < text.length) after[it] else null }.toList()

        /** Every character on its own, which a division takes only where no word covers it. */
        private fun charactersAlone(words: List<PlacedWord>): Set<PlacedWord> {
            val known = words.mapTo(HashSet()) { it.start to it.end }
            return buildSet {
                var index = 0
                while (index < text.length) {
                    val next = text.offsetByCodePoints(index, 1)
                    if (index to next !in known) add(PlacedWord(index, next, null))
                    index = next
                }
            }
        }

        private fun cost(step: PlacedWord): Double = when {
            step in alone -> text.codePointAt(step.start).let { character ->
                if (ChineseText.isHan(character)) UNKNOWN_CHARACTER_COST else if (ChineseText.isWordCharacter(character)) LETTER_COST else 0.0
            }
            else -> WORD_COST + ln((step.rank ?: UNLISTED_RANK).toDouble())
        }
    }

    /** Words that no frequency list has are taken as rarer than all it lists (wordfreq's has 100,000). */
    private const val UNLISTED_RANK = 300_000

    /** Added for each word, as by Zipf's law a word's share of the text is about 1 / (12 · rank). */
    private const val WORD_COST = 2.5

    /** More than any word costs, so a character is left alone only where no word has it. */
    private const val UNKNOWN_CHARACTER_COST = 20.0

    /** Enough for a letter to go with the word that has it: T恤, not T and 恤. */
    private const val LETTER_COST = 5.0

    /** A division that is this much less likely (a factor of e^5, about 150) is still worth showing. */
    private const val MAX_EXTRA_COST = 5.0

    /** Other divisions of one stretch that are kept, the likelier first. */
    private const val MAX_OTHERS = 3
}
