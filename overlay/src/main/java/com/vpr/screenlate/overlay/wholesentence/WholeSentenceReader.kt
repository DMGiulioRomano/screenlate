package com.vpr.screenlate.overlay.wholesentence

import com.vpr.screenlate.core.common.language.LanguageSupport
import com.vpr.screenlate.dictionary.api.FrequencySort
import com.vpr.screenlate.dictionary.api.YomitanSorter
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.model.TermEntry
import com.vpr.screenlate.overlay.sentence.FoundWord
import com.vpr.screenlate.overlay.sentence.walkSentence
import kotlinx.coroutines.CancellationException

/**
 * Reads a Chinese sentence: its words, the reading and the first meaning of each, and the expressions among them.
 *
 * @param dictionaries titles of the dictionaries with definitions, in the user's order.
 * @param frequencyModes [com.vpr.screenlate.dictionary.api.DictionaryLookup.frequencyModes].
 * @param lookup every word that starts the text it gets, up to [MAX_WORD_LENGTH] characters.
 */
internal class WholeSentenceReader(
    private val support: LanguageSupport,
    private val dictionaries: List<String>,
    private val frequencyModes: Map<String, String>,
    private val lookup: suspend (String) -> List<LookupResult>,
) {
    private val readings = WordReadings(support)
    private val otherSpelling = OtherSpelling(support)

    /**
     * Long sentences take a while, so each part of [sentence] goes to [onProgress] with those before it as soon as it
     * is read. Only one part's dictionary entries are held at a time.
     */
    suspend fun read(sentence: String, onProgress: suspend (WholeSentence) -> Unit = {}): WholeSentence {
        val text = ChineseText.withFullCommas(sentence)
        var result = WholeSentence()
        var start = 0
        while (start < text.length) {
            val part = findWords(text, start)
            val found = part.words
            val frequency = mainFrequency(found)
            result = WholeSentence(
                sections = result.sections + PartReader(sentence, part, frequency).sections(divide(text, part, frequency)),
                byLength = result.byLength || frequency == null && found.isNotEmpty(),
            )
            if (part.end < text.length) onProgress(result)
            start = part.end
        }
        return result
    }

    /**
     * What the dictionaries have for the word that the character at [at] of [text] is in, when the word begins before
     * it (牺牲 at 牲); empty otherwise. Where the text can be divided in several ways the likely one counts, as in
     * [read]: in 研究生命, 命 is in 生命 and 生 begins its word. The results have their start in [text].
     */
    suspend fun wordAround(text: String, at: Int): List<LookupResult> {
        val start = ChineseText.earliestStart(text, at, MAX_AROUND)
        val limit = minOf(text.length, at + MAX_AROUND)
        val words = mutableListOf<Found>()
        var reach = at
        var offset = start
        // To the first place from [at] on that no word goes over: the text after it changes nothing before it.
        while (offset < at || reach > at && offset < reach) {
            words += wordsAt(text, offset, MAX_AROUND).filter { it.end <= limit }
            reach = maxOf(reach, words.maxOfOrNull { it.end } ?: at)
            offset += Character.charCount(text.codePointAt(offset))
        }
        if (reach == at) return emptyList()
        val part = Part(start, reach, withoutFalseRedirects(text, words))
        val word = divide(text, part, mainFrequency(part.words))
            .flatMap { it.divisions.first().zipWithNext() }
            .firstOrNull { (from, to) -> from < at && to > at }
            ?: return emptyList()
        return part.word(word.first, word.second)?.entries.orEmpty().map { it.copy(start = word.first) }
    }

    private fun divide(text: String, part: Part, frequency: String?): List<DividedStretch> {
        if (frequency == null) return listOf(DividedStretch(listOf(longest(text, part))))
        return WordDivision.divide(text.substring(part.start, part.end), part.words.map { it.placed(part.start, frequency) })
            .map { stretch -> DividedStretch(stretch.divisions.map { places -> places.map { it + part.start } }) }
    }

    /** A word found at [start], with every entry the dictionaries have for it, or those they redirect it to. */
    private class Found(val start: Int, val end: Int, entries: List<LookupResult>) {
        val entries = entries.ownFirst()
        val isRedirect = this.entries.first().isRedirect

        /** The frequency of an entry reached by a redirect is that of another spelling. */
        fun placed(offset: Int, frequency: String) =
            PlacedWord(start - offset, end - offset, if (isRedirect) OTHER_SPELLING_RANK else rank(frequency))

        private fun rank(frequency: String): Int? = entries
            .flatMap { it.term.frequencies }
            .filter { it.dictionary == frequency }
            .mapNotNull { YomitanSorter.averageRank(listOf(it)) }
            .minOrNull()
    }

    /** The words found between [start] and [end], where no word goes over either. */
    private class Part(val start: Int, val end: Int, val words: List<Found>) {
        private val places = words.associateBy { it.start to it.end }

        fun word(start: Int, end: Int): Found? = places[start to end]
    }

    /** The words from [start] to a clause's end that none of them crosses. */
    private suspend fun findWords(text: String, start: Int): Part {
        val words = mutableListOf<Found>()
        var reach = start
        var offset = start
        while (offset < text.length) {
            val clause = offset > start && !ChineseText.isWordCharacter(text.codePointBefore(offset))
            val length = offset - start
            if (offset >= reach && (clause && length >= MIN_PART_LENGTH || length >= MAX_PART_LENGTH)) break
            val found = wordsOrClauseAt(text, offset)
            words += found
            reach = maxOf(reach, found.maxOfOrNull { it.end } ?: offset)
            offset += Character.charCount(text.codePointAt(offset))
        }
        return Part(start, offset, withoutFalseRedirects(text, words))
    }

    /** [words] without those that only redirect to a word which is not another spelling of the text ([OtherSpelling]). */
    private fun withoutFalseRedirects(text: String, words: List<Found>): List<Found> {
        fun Found.isCharacter() = text.codePointCount(start, end) == 1
        val characters = words.filter { it.isCharacter() && !it.isRedirect }.associate { word -> word.start to word.entries.mapNotNull { it.term.writtenReading } }
        return words.mapNotNull { word ->
            if (!word.isRedirect || word.isCharacter()) return@mapNotNull word
            val written = text.substring(word.start, word.end)
            val same = word.entries.filter { entry -> otherSpelling.isOf(written, entry.term) { characters[word.start + it].orEmpty() } }
            if (same.isEmpty()) null else Found(word.start, word.end, same)
        }
    }

    /** The words of up to [length] characters that begin at [offset]. */
    private suspend fun wordsAt(text: String, offset: Int, length: Int = MAX_WORD_LENGTH): List<Found> {
        if (!ChineseText.startsWord(text, offset)) return emptyList()
        val source = text.substring(offset, minOf(text.length, offset + length))
        return entries(source)
            .filter { it.matched.isNotEmpty() && source.startsWith(it.matched) && ChineseText.hasHan(it.matched) }
            .groupBy { it.matched.length }
            .map { (length, entries) -> Found(offset, offset + length, entries) }
    }

    /** [wordsAt] with the whole clause that begins there, where a dictionary has it with a comma. */
    private suspend fun wordsOrClauseAt(text: String, offset: Int): List<Found> {
        val found = wordsAt(text, offset)
        val clause = ChineseText.clauseEnd(text, offset)
        if (clause == null || found.any { it.end >= clause && !it.isRedirect }) return found
        val expression = expressionWithComma(text, offset, clause) ?: return found
        return found.filterNot { it.end == clause } + expression
    }

    /** A whole clause that dictionaries write with a comma: 说曹操曹操到 as 说曹操，曹操到. */
    private suspend fun expressionWithComma(text: String, start: Int, end: Int): Found? {
        val length = end - start
        if (length !in EXPRESSION_LENGTHS) return null
        for (half in listOf(length / 2, length / 2 - 1, length / 2 + 1).distinct()) {
            val written = text.substring(start, start + half) + ChineseText.COMMA + text.substring(start + half, end)
            val entries = entries(written).filter { it.matched == written }
            if (entries.isNotEmpty()) return Found(start, end, entries)
        }
        return null
    }

    private suspend fun entries(text: String): List<LookupResult> = try {
        lookup(text)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * The frequency dictionary to divide by: the one that tells the most words apart, as a list of levels (HSK) gives
     * many words the same number. Null when none ranks words.
     */
    private fun mainFrequency(words: List<Found>): String? = words.asSequence()
        .flatMap { it.entries }
        .flatMap { it.term.frequencies }
        .filter { FrequencySort.isRankBased(frequencyModes[it.dictionary]) }
        .groupBy { it.dictionary }
        .mapValues { (_, groups) -> groups.mapNotNullTo(HashSet()) { YomitanSorter.averageRank(listOf(it)) }.size }
        .filterValues { it > 0 }
        .maxByOrNull { it.value }?.key

    /** The places where the longest words begin, each taken after the one before, as in a note's sentence. */
    private fun longest(text: String, part: Part): List<Int> {
        val words = part.words.groupBy { it.start }.mapValues { (_, found) -> found.maxBy { it.end } }
        val places = mutableListOf(part.start)
        walkSentence(text.substring(part.start, part.end), support) { offset ->
            words[part.start + offset]?.let { FoundWord(it.end - it.start, it) }
        }.forEach { places += places.last() + it.text.length }
        return places
    }

    /** Turns the divisions of [part] into what the view shows; [sentence] is the text as written. */
    private inner class PartReader(private val sentence: String, private val part: Part, private val frequency: String?) {
        private val chosenEnds = HashMap<Int, Int>()
        private val chosenStarts = HashMap<Int, Int>()
        private val described = HashMap<Pair<Int, Int>, WordInDictionary?>()

        suspend fun sections(divided: List<DividedStretch>): List<SentenceSection> {
            divided.flatMap { it.divisions.first().zipWithNext() }.forEach { (start, end) ->
                chosenEnds[start] = end
                chosenStarts[end] = start
            }
            return divided.map { stretch -> SentenceSection(stretch.divisions.map { words(it) }) }
        }

        private suspend fun words(places: List<Int>): List<SentenceWord> {
            val pieces = places.zipWithNext()
            val first = places.first()
            val ends = pieces.toMap()
            return walkSentence(sentence.substring(first, places.last()), support) { offset ->
                val start = first + offset
                ends[start]?.let { end -> part.word(start, end) }?.let { FoundWord(it.end - it.start, it) }
            }.flatMap { (text, found) -> if (found == null) withoutWord(text) else listOf(word(text, found, pieces)) }
        }

        /** Chinese characters no dictionary has, apart from punctuation, digits and Latin text. */
        private fun withoutWord(text: String): List<SentenceWord> =
            ChineseText.runs(text).map { (run, chinese) -> SentenceWord(run, unknown = chinese) }

        private suspend fun word(text: String, found: Found, pieces: List<Pair<Int, Int>>): SentenceWord {
            val index = pieces.indexOf(found.start to found.end)
            val before = pieces.getOrNull(index - 1) ?: chosenStarts[found.start]?.let { it to found.start }
            val after = pieces.getOrNull(index + 1) ?: chosenEnds[found.end]?.let { found.end to it }
            val entry = described(found) ?: return SentenceWord(text, unknown = true)
            val chosen = readings.choose(text, entry.readings, before?.let(::nextWord), after?.let(::nextWord))
            val term = chosen.result.term
            val label = Definitions(term.glossaries).label
            return SentenceWord(
                text = text,
                expression = term.expression,
                reading = term.writtenReading ?: readingByCharacters(found),
                meaning = meaning(chosen.definitions),
                label = label,
                words = if (label == null) emptyList() else inside(found),
            )
        }

        /** The reading of a word that its dictionary gives none for: 看着 as 看 and 着. */
        private suspend fun readingByCharacters(found: Found): String? {
            if (sentence.codePointCount(found.start, found.end) == 1) return null
            val readings = inside(found).map { it.reading ?: return null }
            return readings.reduce { reading, next -> if (next.first() in "āáǎàēéěèōóǒòaeo") "$reading'$next" else reading + next }
        }

        private suspend fun inside(found: Found): List<SentenceWord> {
            val words = part.words.map { it.placed(part.start, frequency.orEmpty()) }
            val text = sentence.substring(part.start, part.end)
            return words(WordDivision.within(text, words, found.start - part.start, found.end - part.start).map { it + part.start })
        }

        private fun nextWord(place: Pair<Int, Int>): NextWord? {
            val entry = part.word(place.first, place.second)?.let(::described) ?: return null
            val text = sentence.substring(place.first, place.second)
            val next = { chosenEnds[place.second]?.let { nextWord(place.second to it) } }
            return NextWord(text, next) { readings.choose(text, entry.readings, null, null).definitions.isVerb }
        }

        private fun described(found: Found): WordInDictionary? =
            described.getOrPut(found.start to found.end) { WordInDictionary.of(found.entries, dictionaries) }
    }

    /** The first meaning; for a word that only points to another (variant of …), the other's as well. */
    private suspend fun meaning(definitions: Definitions): String {
        for (word in definitions.reference) {
            val entry = WordInDictionary.of(entries(word).filter { it.matched == word }.ownFirst(), dictionaries) ?: continue
            val meaning = readings.choose(word, entry.readings, null, null).definitions
            if (meaning.first.isNotEmpty() && meaning.reference.isEmpty()) return "${definitions.first}: ${meaning.first}"
        }
        return definitions.first
    }

    /** Entries without a reading have none, or their headword in its place. */
    private val TermEntry.writtenReading: String? get() = reading.takeIf { it.isNotEmpty() && it != expression }

    /** The readings of a word in the first of the user's dictionaries that has it. */
    private class WordInDictionary(val readings: List<WordReading>) {
        companion object {
            fun of(entries: List<LookupResult>, dictionaries: List<String>): WordInDictionary? {
                val titles = entries.flatMapTo(LinkedHashSet()) { entry -> entry.term.glossaries.map { it.dictionary } }
                val title = dictionaries.firstOrNull { it in titles } ?: titles.firstOrNull() ?: return null
                val readings = entries.mapNotNull { entry ->
                    val own = entry.term.glossaries.filter { it.dictionary == title }
                    if (own.isEmpty()) null else WordReading(entry, Definitions(own))
                }
                return WordInDictionary(readings)
            }
        }
    }

    companion object {
        /** The longest headwords have 19 characters (sayings of two halves). */
        const val MAX_WORD_LENGTH = 20

        /** The longest words that [wordAround] finds, as each character they can begin at is looked up. */
        const val MAX_AROUND = 8

        /** Clauses shorter than this are read together: the view changes less often. */
        private const val MIN_PART_LENGTH = 24

        /** A part ends here even without punctuation. */
        private const val MAX_PART_LENGTH = 120

        private val EXPRESSION_LENGTHS = 6..16

        /** Rarer than the words no list has, so two common characters (真 + 像) come before a spelling of 真相. */
        private const val OTHER_SPELLING_RANK = 1_000_000
    }
}
