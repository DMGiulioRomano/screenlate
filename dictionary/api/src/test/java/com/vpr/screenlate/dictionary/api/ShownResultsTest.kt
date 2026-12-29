package com.vpr.screenlate.dictionary.api

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.MappedText
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.dictionary.api.model.FrequencyGroup
import com.vpr.screenlate.dictionary.api.model.FrequencyValue
import com.vpr.screenlate.dictionary.api.model.Glossary
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.model.TermEntry
import com.vpr.screenlate.dictionary.api.model.Transform
import com.vpr.screenlate.dictionary.api.settings.LookupSettings
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ShownResultsTest {
    private val chinese = Language.CHINESE.support
    private val order = listOf("CC-CEDICT", "Wiktionary", "Frequency")

    private fun result(
        expression: String,
        reading: String,
        dictionary: String,
        matched: String = expression,
        trace: List<Transform> = emptyList(),
        frequency: Int? = null,
        meaning: String = "$dictionary $expression",
    ) = LookupResult(
        matched = matched,
        deinflected = expression,
        trace = trace,
        term = TermEntry(
            expression,
            reading,
            glossaries = listOf(Glossary(dictionary, "[\"$meaning\"]")),
            frequencies = listOfNotNull(frequency?.let { FrequencyGroup("Frequency", listOf(FrequencyValue(it))) }),
        ),
    )

    @Test
    fun `a word found through its simplified spelling shows the spelling that was read`() {
        val found = result("圖書館", "túshūguǎn", "Wiktionary", matched = "图书馆", trace = listOf(Transform("Simplified-Chinese")))

        val shown = found.asShown(chinese)

        assertThat(shown.term.expression).isEqualTo("图书馆")
        assertThat(shown.deinflected).isEqualTo("图书馆")
        assertThat(shown.trace).isEmpty()
    }

    @Test
    fun `other form-of words keep their lemma and the reading loses its numbered pinyin`() {
        val found = result("走", "zǒu (zou³)", "Wiktionary", matched = "行", trace = listOf(Transform("alt-of")))

        val shown = found.asShown(chinese)

        assertThat(shown.term.expression).isEqualTo("走")
        assertThat(shown.term.reading).isEqualTo("zǒu")
        assertThat(shown.trace).containsExactly(Transform("alt-of"))
    }

    @Test
    fun `the same word from several dictionaries becomes one entry in the first one's place`() {
        val results = listOf(
            result("图书馆", "túshūguǎn", "Wiktionary"),
            result("图书", "túshū", "CC-CEDICT"),
            result("图书馆", "túshūguǎn", "CC-CEDICT", frequency = 3000),
        )

        val merged = results.mergeSameWords(order, chinese)

        assertThat(merged.map { it.term.expression }).containsExactly("图书馆", "图书").inOrder()
        assertThat(merged[0].term.glossaries.map { it.dictionary }).containsExactly("CC-CEDICT", "Wiktionary").inOrder()
        assertThat(merged[0].term.frequencies).hasSize(1)
    }

    @Test
    fun `readings spaced differently are one word`() {
        val results = listOf(result("你好", "nǐhǎo", "CC-CEDICT"), result("你好", "nǐ hǎo", "Wiktionary"))

        val merged = results.mergeSameWords(order, chinese)

        assertThat(merged).hasSize(1)
        assertThat(merged[0].term.reading).isEqualTo("nǐhǎo")
        assertThat(merged[0].term.glossaries.map { it.dictionary }).containsExactly("CC-CEDICT", "Wiktionary").inOrder()
    }

    @Test
    fun `words of another reading stay apart`() {
        val results = listOf(result("行", "xíng", "CC-CEDICT"), result("行", "háng", "CC-CEDICT"))

        assertThat(results.mergeSameWords(order, chinese)).hasSize(2)
    }

    @Test
    fun `a word without a reading has none under its other spelling either`() {
        // Entries without a reading come with their headword in its place.
        val shown = result("看著", "看著", "Wiktionary", matched = "看着", trace = listOf(Transform("Simplified-Chinese", form = true))).asShown(chinese)

        assertThat(shown.term.expression).isEqualTo("看着")
        assertThat(shown.isReadingless()).isTrue()
    }

    @Test
    fun `a word that is a surname too has its own reading, and its own definitions come first`() {
        // What the popup and notes ({reading}, {glossary}, {sentence-furigana}) get.
        val results = listOf(
            result("能", "Néng", "CC-CEDICT", meaning = "surname Neng", frequency = 48),
            result("能", "néng", "CC-CEDICT", meaning = "can", frequency = 48),
            result("能", "néng", "Wiktionary", meaning = "to be able to"),
        )

        for (found in listOf(results, listOf(results[0], results[2], results[1]), listOf(results[1], results[0], results[2]))) {
            val merged = found.mergeSameWords(order, chinese).single()
            assertThat(merged.term.reading).isEqualTo("néng")
            assertThat(merged.term.glossaries.map { it.content })
                .containsExactly("""["can"]""", """["surname Neng"]""", """["to be able to"]""").inOrder()
            assertThat(merged.term.frequencies).hasSize(1)
        }
    }

    @Test
    fun `a word that is a surname too keeps its place among the results`() {
        val results = listOf(
            result("还", "Huán", "CC-CEDICT", meaning = "surname Huan"),
            result("还", "hái", "CC-CEDICT", meaning = "still"),
            result("还", "huán", "CC-CEDICT", meaning = "to pay back"),
        )

        assertThat(results.mergeSameWords(order, chinese).map { it.term.reading }).containsExactly("huán", "hái").inOrder()
    }

    @Test
    fun `a name another dictionary writes in lower case keeps the first dictionary's capital`() {
        val results = listOf(result("大阪", "Dàbǎn", "CC-CEDICT"), result("大阪", "dàbǎn", "Wiktionary"), result("大阪", "dàbǎn", "Wiktionary"))

        assertThat(results.mergeSameWords(order, chinese).single().term.reading).isEqualTo("Dàbǎn")
        assertThat(listOf(result("北京", "Běijīng", "CC-CEDICT")).mergeSameWords(order, chinese).single().term.reading).isEqualTo("Běijīng")
    }

    @Test
    fun `readings that differ in capitals stay apart outside Chinese`() {
        val results = listOf(result("Essen", "Essen", "Wiktionary"), result("Essen", "essen", "Wiktionary"))

        assertThat(results.mergeSameWords(order, Language.GERMAN.support)).isEqualTo(results)
    }

    @Test
    fun `with one script fixed a word gives way to its spelling in that script`() {
        val results = listOf(
            result("头发", "tóufa", "CC-CEDICT", frequency = 2000),
            result("头", "tóu", "CC-CEDICT"),
            result("頭髮", "tóufa", "CC-CEDICT", matched = "頭髮"),
        )

        val shown = results.inScript("zh-Hant", chinese, order)

        assertThat(shown.map { it.term.expression }).containsExactly("頭髮", "头").inOrder()
        assertThat(shown[0].term.frequencies).hasSize(1)
    }

    @Test
    fun `a word no dictionary spells in the fixed script stays`() {
        val results = listOf(result("头发", "tóufa", "CC-CEDICT"))

        assertThat(results.inScript("zh-Hant", chinese, order).map { it.term.expression }).containsExactly("头发")
    }

    @Test
    fun `a word is spelled in the other script as the dictionaries list it with its reading`() = runTest {
        val listed = mapOf("乾" to "gān", "幹" to "gàn", "干" to "gān", "干涉" to "gān shè", "髮" to "fà", "頭髮" to "tóu fa")
        suspend fun spell(expression: String, reading: String, tag: String) = spelling(expression, reading, tag, chinese) {
            listOfNotNull(listed[it]?.let { reading -> result(it, reading, "CC-CEDICT") })
        }

        // 干 has several Traditional forms; the reading tells them apart.
        assertThat(spell("干", "gān", "zh-Hant")).isEqualTo("乾")
        assertThat(spell("干", "gàn", "zh-Hant")).isEqualTo("幹")
        // Written alike in both scripts: itself, as the dictionary lists it.
        assertThat(spell("干涉", "gānshè", "zh-Hant")).isEqualTo("干涉")
        assertThat(spell("头发", "tóufa", "zh-Hant")).isEqualTo("頭髮")
        // Nothing listed: the most likely form.
        assertThat(spell("发", "fā", "zh-Hant")).isEqualTo("發")
        assertThat(spell("發", "fā", "zh-Hans")).isEqualTo("发")
        // Already in the script, or the same in both.
        assertThat(spell("發", "fā", "zh-Hant")).isEqualTo("發")
        assertThat(spell("你好", "nǐhǎo", "zh-Hant")).isEqualTo("你好")
    }

    @Test
    fun `a word takes its own script, then the text's, then the setting's`() {
        val settings = LookupSettings(script = "zh-Hans")
        assertThat(scriptTag("電腦", "zh-Hans", settings, chinese)).isEqualTo("zh-Hant")
        assertThat(scriptTag("中文", "zh-Hant", settings, chinese)).isEqualTo("zh-Hant")
        assertThat(scriptTag("中文", null, settings, chinese)).isEqualTo("zh-Hans")
        assertThat(scriptTag("電腦", null, settings.copy(fixedScript = true), chinese)).isEqualTo("zh-Hans")
        assertThat(scriptTag("water", null, LookupSettings(), Language.ENGLISH.support)).isNull()
    }

    @Test
    fun `romanian leaves out moldovan cyrillic headwords and keeps the rest`() {
        val romanian = Language.ROMANIAN.support
        val altOf = listOf(Transform("alt-of"))
        val cyrillic = result("есте", "", "Wiktionary", matched = "este", trace = altOf)
        assertThat(cyrillic.shownBy(romanian)).isNull()
        val este = result("este", "", "Wiktionary")
        assertThat(este.shownBy(romanian)).isSameInstanceAs(este)
        assertThat(cyrillic.shownBy(Language.RUSSIAN.support)).isSameInstanceAs(cyrillic)
        val serbian = result("кућа", "", "Wiktionary", matched = "kuća", trace = listOf(Transform("Cyrillic")))
        assertThat(serbian.shownBy(Language.SERBIAN.support)).isNull()
    }

    @Test
    fun `chains through an ignored form tag are dropped and a word reached only through them is left out`() {
        val classifier = Transform("classifier")
        val tags = setOf("classifier")
        val noun = result("bàn", "", "Wiktionary", matched = "cái", trace = listOf(classifier))
        assertThat(noun.withoutChainsThrough(tags)).isNull()
        val altOf = listOf(Transform("alt-of"))
        val both = noun.copy(otherTraces = listOf(altOf))
        assertThat(both.withoutChainsThrough(tags)).isEqualTo(noun.copy(trace = altOf))
        val word = result("cái", "", "Wiktionary")
        assertThat(word.withoutChainsThrough(tags)).isSameInstanceAs(word)
        val hanNom = result("車", "", "Wiktionary", matched = "xa", trace = listOf(Transform("Hán-Nôm")))
        assertThat(hanNom.withoutChainsThrough(tags)).isSameInstanceAs(hanNom)
        assertThat(noun.withoutChainsThrough(emptySet())).isSameInstanceAs(noun)
        // Malay "baca" is found itself and, through its Jawi spelling, again (baca → باچ → baca).
        val jawi = Transform("Jawi")
        val baca = result("baca", "", "Wiktionary")
            .copy(otherTraces = listOf(listOf(jawi, jawi), listOf(Transform("alt-of"), jawi)))
        assertThat(baca.withoutChainsThrough(Language.MALAY.support.ignoredFormTags))
            .isEqualTo(baca.copy(otherTraces = emptyList()))
        // A Kyrgyz or Kazakh one-letter word reaches the entry of the Arabic letter it stands for (а → ا).
        val letter = result("ا", "", "Wiktionary", matched = "а", trace = listOf(Transform("Cyrillic")))
        assertThat(letter.withoutChainsThrough(Language.KYRGYZ.support.ignoredFormTags)).isNull()
        val sometimes = letter.copy(trace = listOf(Transform("Cyrillic sometimes")))
        assertThat(sometimes.withoutChainsThrough(Language.KAZAKH.support.ignoredFormTags)).isNull()
        // Other languages keep every form-of result.
        for (language in Language.entries - Language.VIETNAMESE - Language.THAI) {
            assertThat(noun.withoutChainsThrough(language.support.ignoredFormTags)).isSameInstanceAs(noun)
        }
    }

    @Test
    fun `a spelling tag of another language's dictionary leaves the lemma in place`() {
        val found = result("圖書館", "", "Wiktionary", matched = "图书馆", trace = listOf(Transform("Simplified-Chinese")))
        for (language in Language.entries - Language.CHINESE) {
            val shown = found.asShown(language.support)
            assertThat(shown.term.expression).isEqualTo("圖書館")
            assertThat(shown.trace).containsExactly(Transform("Simplified-Chinese"))
        }
    }

    @Test
    fun `readings spaced differently stay apart outside Chinese`() {
        val results = listOf(result("日本語", "にほんご", "Jitendex"), result("日本語", "にほん ご", "Wiktionary"))
        assertThat(results.mergeSameWords(order, Language.JAPANESE.support)).hasSize(2)
    }

    @Test
    fun `a match that ends before a stress or tone mark is left out of a word lookup`() {
        fun shown(text: String, language: Language, vararg matched: String) =
            matched.map { result(it, "", "Wiktionary", matched = it) }
                .fromVariant(text, MappedText.identity(text), language.support)
                .map { it.matched }

        assertThat(shown("ко\u0301шка сидит", Language.RUSSIAN, "ко\u0301шка", "ко")).containsExactly("ко\u0301шка")
        assertThat(shown("hoa\u0300 bi\u0300nh", Language.VIETNAMESE, "hoa\u0300 bi\u0300nh", "hoa\u0300 bi", "hoa"))
            .containsExactly("hoa\u0300 bi\u0300nh")
        // A match up to a space, a precomposed letter or the end of the text stays.
        assertThat(shown("кошка сидит", Language.RUSSIAN, "кошка", "кошка сидит")).containsExactly("кошка", "кошка сидит")
        assertThat(shown("hòa bình", Language.VIETNAMESE, "hòa")).containsExactly("hòa")
        // Lookups by letters keep every match, as before.
        assertThat(shown("か\u3099き", Language.JAPANESE, "か")).containsExactly("か")
    }

    @Test
    fun `a match of a converted text points at the source characters`() {
        val variant = MappedText.identity("1人").replace(Regex("1"), "一")
        val shown = listOf(result("一人", "ひとり", "Jitendex", matched = "一人"))
            .fromVariant("1人", variant, Language.JAPANESE.support)
        assertThat(shown.single().matched).isEqualTo("1人")
        assertThat(shown.single().preprocessorSteps).isEqualTo(1)
    }

    @Test
    fun `mergeSpellingVariants combines entries with same reading and primary glossary`() {
        val shared = """["to see"]"""
        val different = """["to examine"]"""
        fun entry(expression: String, reading: String, content: String, termTags: String = "") = LookupResult(
            matched = "みる",
            deinflected = "みる",
            term = TermEntry(expression, reading, glossaries = listOf(Glossary("Jitendex", content, termTags = termTags))),
        )
        val merged = listOf(
            entry("見る", "みる", shared, termTags = "★"),
            entry("観る", "みる", shared, termTags = "rK"),
            entry("診る", "みる", different),
            entry("みる", "", shared),
        ).mergeSpellingVariants(listOf("Jitendex"), Language.JAPANESE.support)

        assertThat(merged.map { it.term.expression }).containsExactly("見る", "診る").inOrder()
        assertThat(merged[0].term.alternativeExpressions).containsExactly("観る", "みる").inOrder()
        // Identical glossary content must not be duplicated when termTags differ.
        assertThat(merged[0].term.glossaries).hasSize(1)
        assertThat(merged[1].term.alternativeExpressions).isEmpty()
    }

    @Test
    fun `reading-less entry merges with entry having reading when reading is unambiguous`() {
        val wty = result("感心", "感心", "wty-ja-ja")
        val kolobok = result("感心", "かんしん", "Колобок 400k", frequency = 2105)

        val merged = listOf(wty, kolobok).mergeSameWords(listOf("wty-ja-ja", "Колобок 400k"), Language.JAPANESE.support)

        assertThat(merged).hasSize(1)
        assertThat(merged[0].term.expression).isEqualTo("感心")
        assertThat(merged[0].term.reading).isEqualTo("かんしん")
        assertThat(merged[0].term.glossaries.map { it.dictionary }).containsExactly("wty-ja-ja", "Колобок 400k").inOrder()
        assertThat(merged[0].term.frequencies).hasSize(1)
    }

    @Test
    fun `reading-less entry does not merge when there are multiple distinct readings`() {
        val readingless = result("角", "角", "wty-ja-ja")
        val tsuno = result("角", "つの", "Колобок 400k")
        val kado = result("角", "かど", "Колобок 400k")

        val merged = listOf(readingless, tsuno, kado).mergeSameWords(listOf("wty-ja-ja", "Колобок 400k"), Language.JAPANESE.support)

        assertThat(merged).hasSize(3)
        assertThat(merged.map { it.term.reading }).containsExactly("角", "つの", "かど").inOrder()
    }

    @Test
    fun `reading-less entry with empty reading merges with entry having reading when reading is unambiguous`() {
        val emptyReading = result("word", "", "English-Dict")
        val withReading = result("word", "wɜːd", "IPA-Dict")

        val merged = listOf(emptyReading, withReading).mergeSameWords(listOf("English-Dict", "IPA-Dict"), Language.ENGLISH.support)

        assertThat(merged).hasSize(1)
        assertThat(merged[0].term.expression).isEqualTo("word")
        assertThat(merged[0].term.reading).isEqualTo("wɜːd")
        assertThat(merged[0].term.glossaries.map { it.dictionary }).containsExactly("English-Dict", "IPA-Dict").inOrder()
    }
}
