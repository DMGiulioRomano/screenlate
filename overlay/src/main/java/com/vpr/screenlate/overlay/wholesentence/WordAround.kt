package com.vpr.screenlate.overlay.wholesentence

import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.dictionary.api.DictionaryLookup
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.settings.LookupSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Finds the word around the character the bubble aims at ([WholeSentenceReader.wordAround]); one call at a time. */
internal class WordAround(private val lookup: DictionaryLookup) {
    private val recent = RecentLookups()
    private var frequencyModes: Map<String, String>? = null
    private var settings: LookupSettings? = null

    /**
     * What the popup shows for the character at [aimedAt] of [text]: the word it is in, when it begins before that
     * character, then what is found from the character on, as at any other place.
     */
    suspend fun lookup(text: String, aimedAt: Int, language: Language, fromOcr: Boolean): List<LookupResult> {
        val around = withContext(Dispatchers.Default) {
            forgetIfChanged(language)
            WholeSentenceReader(language.support, lookup.termDictionaries(language), lookup.frequencyModes()) { start ->
                recent.of(start) { lookup.wordsFrom(start, language) }
            }.wordAround(text, aimedAt)
        }
        return first(around, lookup.lookup(text.substring(aimedAt), language, fromOcr = fromOcr), aimedAt)
    }

    private suspend fun forgetIfChanged(language: Language) {
        // Another map each time the dictionaries change, also when it says the same.
        val modes = lookup.frequencyModes()
        val now = lookup.settings(language)
        if (modes !== frequencyModes || now != settings) recent.clear()
        frequencyModes = modes
        settings = now
    }

    companion object {
        /** The word [around] the character at [aimedAt] before its [own] results, which all stay. */
        fun first(around: List<LookupResult>, own: List<LookupResult>, aimedAt: Int): List<LookupResult> =
            (around + own.map { it.copy(start = aimedAt) }).distinctBy { it.term.expression to it.term.reading }
    }
}

/**
 * The last lookups: the next character of a line needs nearly the same ones as the one before, and the bubble goes over
 * many of them.
 */
internal class RecentLookups {
    private val results = object : LinkedHashMap<String, List<LookupResult>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, List<LookupResult>>) = size > KEPT
    }

    suspend fun of(text: String, lookup: suspend () -> List<LookupResult>): List<LookupResult> =
        results[text] ?: lookup().also { results[text] = it }

    fun clear() = results.clear()

    private companion object {
        /** A character needs up to 15, and those of the character before it are nearly the same. */
        const val KEPT = 24
    }
}

/** Every word that starts [text], for a [WholeSentenceReader]. */
internal suspend fun DictionaryLookup.wordsFrom(text: String, language: Language): List<LookupResult> =
    lookup(text, language, scanLength = WholeSentenceReader.MAX_WORD_LENGTH, extraEntries = false, allResults = true)
