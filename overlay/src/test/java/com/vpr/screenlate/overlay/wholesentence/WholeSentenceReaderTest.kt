package com.vpr.screenlate.overlay.wholesentence

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.language.ChineseSupport
import com.vpr.screenlate.dictionary.api.model.FrequencyGroup
import com.vpr.screenlate.dictionary.api.model.FrequencyValue
import com.vpr.screenlate.dictionary.api.model.Glossary
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.model.TermEntry
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test

class WholeSentenceReaderTest {
    private val dictionary = FakeDictionary().apply {
        word("他", "tā", "he", 13)
        word("我", "wǒ", "I", 5)
        word("在", "zài", "at", 3)
        word("的", "de", "of", 1)
        word("有", "yǒu", "to have", 7)
        word("了", "le", "(completed action marker)", 4)
        word("了", "liǎo", "to finish", 4)
        word("研究", "yánjiū", "to study", 219)
        word("研究生", "yánjiūshēng", "graduate student", 3609)
        word("生命", "shēngmìng", "life", 746)
        word("命", "mìng", "fate", 2142)
        word("生", "shēng", "to be born", 627)
        word("行", "xíng", "OK", 461)
        word("行", "háng", "(bound form) row", 461)
        word("银行", "yínháng", "bank", 575)
        word("銀行", "yínháng", "bank", 575)
        word("行长", "hángzhǎng", "bank president", 13_684)
        word("长", "cháng", "long", 175)
        word("长", "zhǎng", "chief", 175)
        word("很", "hěn", "very", 50)
        word("画蛇添足", "huàshétiānzú", "to add feet to the snake (idiom)", 90_000)
        word("畫蛇添足", "huàshétiānzú", "to add feet to the snake (idiom)", 90_000)
        word("画", "huà", "to draw", 1543)
        word("蛇", "shé", "snake", 4107)
        word("添", "tiān", "to add", 9047)
        word("足", "zú", "foot", 3363)
        word("马马虎虎", "mǎmahūhū", "so-so", 40_000)
        word("一石二鸟，一箭双雕", "yīshí'èrniǎo,yījiànshuāngdiāo", "two at once (idiom)", null)
        word("说曹操，曹操到", "shuōCáoCāo,CáoCāodào", "see 说曹操曹操就到", null)
        word("说曹操曹操就到", "shuōCáoCāoCáoCāojiùdào", "speak of the devil", null)
        word("说", "shuō", "to speak", 23)
        word("曹操", "CáoCāo", "Cao Cao", 8063)
        word("到", "dào", "to arrive", 27)
        word("T恤", "Txù", "T-shirt", null)
        word("恤", "xù", "sympathy", 9000)
        word("个", "gè", "(measure word)", 30)
    }

    @Test
    fun `words come in order with their reading and first meaning`() = runTest {
        val words = words("他在研究生命。")
        assertThat(words.map { it.text }).containsExactly("他", "在", "研究", "生命", "。").inOrder()
        assertThat(words[2]).isEqualTo(SentenceWord("研究", "研究", "yánjiū", "to study"))
        assertThat(words.last()).isEqualTo(SentenceWord("。"))
    }

    @Test
    fun `the other likely division is complete too`() = runTest {
        val sections = read("他在研究生命。").sections
        assertThat(sections.map { it.divisions.size }).containsExactly(1, 2, 1).inOrder()
        assertThat(sections[1].divisions[1]).containsExactly(
            SentenceWord("研究生", "研究生", "yánjiūshēng", "graduate student"), SentenceWord("命", "命", "mìng", "fate"),
        ).inOrder()
    }

    @Test
    fun `without frequencies the longest word is taken`() = runTest {
        dictionary.frequencies = false
        val sentence = read("他在研究生命。")
        assertThat(sentence.byLength).isTrue()
        assertThat(sentence.sections.single().divisions.single().map { it.text })
            .containsExactly("他", "在", "研究生", "命", "。").inOrder()
        dictionary.frequencies = true
        assertThat(read("他在研究生命。").byLength).isFalse()
    }

    @Test
    fun `a list of levels does not divide where a list of ranks can`() = runTest {
        dictionary.levels = true
        assertThat(words("他在研究生命。").map { it.text }).contains("生命")
    }

    @Test
    fun `characters take the reading of their word`() = runTest {
        val words = words("银行行长很行了")
        assertThat(words.map { it.text to it.reading })
            .containsExactly("银行" to "yínháng", "行长" to "hángzhǎng", "很" to "hěn", "行" to "xíng", "了" to "le").inOrder()
    }

    @Test
    fun `an idiom is one block with its words inside`() = runTest {
        val idiom = words("他画蛇添足了。")[1]
        assertThat(idiom.copy(words = emptyList()))
            .isEqualTo(SentenceWord("画蛇添足", "画蛇添足", "huàshétiānzú", "to add feet to the snake", ExpressionLabel.IDIOM))
        assertThat(idiom.words.map { it.text to it.meaning })
            .containsExactly("画" to "to draw", "蛇" to "snake", "添" to "to add", "足" to "foot").inOrder()
        assertThat(words("他畫蛇添足")[1].label).isEqualTo(ExpressionLabel.IDIOM)
    }

    @Test
    fun `an expression the dictionary does not mark is one block without a label`() = runTest {
        assertThat(words("他马马虎虎")[1]).isEqualTo(SentenceWord("马马虎虎", "马马虎虎", "mǎmahūhū", "so-so"))
    }

    @Test
    fun `an expression of two halves is found with its comma, another one, a space or none`() = runTest {
        for (text in listOf("一石二鸟，一箭双雕", "一石二鸟,一箭双雕", "一石二鸟 一箭双雕")) {
            val words = words("他$text。")
            assertThat(words.map { it.text }).containsExactly("他", text, "。").inOrder()
            assertThat(words[1].label).isEqualTo(ExpressionLabel.IDIOM)
        }
        val word = words("说曹操曹操到，他在。").first()
        assertThat(word.text).isEqualTo("说曹操曹操到")
        assertThat(word.expression).isEqualTo("说曹操，曹操到")
        // The dictionary only points to the longer form.
        assertThat(word.meaning).isEqualTo("see 说曹操曹操就到: speak of the devil")
        assertThat(word.label).isNull()
    }

    @Test
    fun `punctuation, digits and Latin text stay, without a reading`() = runTest {
        val words = words("“OK”，他有3个T恤 (new)！")
        assertThat(words.joinToString("") { it.text }).isEqualTo("“OK”，他有3个T恤 (new)！")
        assertThat(words.filter { it.reading == null }.map { it.text }).containsExactly("“OK”，", "3", " (new)！").inOrder()
        assertThat(words.none { it.unknown }).isTrue()
        assertThat(words.map { it.text }).contains("T恤")
    }

    @Test
    fun `an unknown word is still there`() = runTest {
        val words = words("他有囧囧，𠮷。")
        assertThat(words.drop(2)).containsExactly(
            SentenceWord("囧囧", unknown = true), SentenceWord("，"), SentenceWord("𠮷", unknown = true), SentenceWord("。"),
        ).inOrder()
    }

    @Test
    fun `without dictionaries the sentence is whole`() = runTest {
        val empty = WholeSentenceReader(ChineseSupport, emptyList(), emptyMap()) { emptyList() }.read("他在，3。")
        assertThat(empty.byLength).isFalse()
        assertThat(empty.sections.flatMap { it.divisions.single() })
            .containsExactly(SentenceWord("他在", unknown = true), SentenceWord("，3。")).inOrder()
        assertThat(reader().read("")).isEqualTo(WholeSentence())
        val failing = WholeSentenceReader(ChineseSupport, emptyList(), emptyMap()) { error("no engine") }
        assertThat(failing.read("他").sections).hasSize(1)
    }

    @Test
    fun `the meaning is of the first dictionary that has the word`() = runTest {
        dictionary.second("研究", "studiare")
        dictionary.second("他", "lui")
        assertThat(words("他研究", "CC-CEDICT", "Wikizionario").map { it.meaning }).containsExactly("he", "to study").inOrder()
        assertThat(words("他研究", "Wikizionario", "CC-CEDICT").map { it.meaning }).containsExactly("lui", "studiare").inOrder()
        // Only the second dictionary has it.
        assertThat(words("生命", "Wikizionario", "CC-CEDICT").single().meaning).isEqualTo("life")
    }

    @Test
    fun `a dictionary without marks shows no label, one with them labels the word wherever it stands`() = runTest {
        dictionary.second("画蛇添足", "fare una cosa inutile")
        val word = words("画蛇添足", "Wikizionario", "CC-CEDICT").single()
        assertThat(word.meaning).isEqualTo("fare una cosa inutile")
        assertThat(word.label).isEqualTo(ExpressionLabel.IDIOM)
        dictionary.second("马马虎虎", "così così")
        assertThat(words("马马虎虎", "Wikizionario", "CC-CEDICT").single().label).isNull()
    }

    @Test
    fun `a long sentence comes in parts, and no part breaks a word`() = runTest {
        val clause = "他在研究生命的银行，"
        val sentence = clause.repeat(10) + "他画蛇添足了。"
        val shown = mutableListOf<WholeSentence>()
        val whole = reader().read(sentence) { shown += it }
        assertThat(shown.size).isAtLeast(3)
        for (part in shown) assertThat(whole.sections.take(part.sections.size)).isEqualTo(part.sections)
        assertThat(whole.sections.joinToString("") { section -> section.divisions.first().joinToString("") { it.text } }).isEqualTo(sentence)
        val unbroken = "他在研究生命的银行有".repeat(40)
        assertThat(reader().read(unbroken).sections.flatMap { it.divisions.first() }.count { it.text == "银行" }).isEqualTo(40)
    }

    @Test
    fun `the page gets only what there is`() = runTest {
        val json = Json.encodeToString(read("他。"))
        assertThat(json).isEqualTo("""{"sections":[{"divisions":[[{"text":"他","expression":"他","reading":"tā","meaning":"he"},{"text":"。"}]]}]}""")
        assertThat(Json.encodeToString(words("画蛇添足").single())).contains(""""label":"idiom"""")
    }

    private fun reader(vararg order: String) =
        WholeSentenceReader(ChineseSupport, order.toList().ifEmpty { listOf("CC-CEDICT") }, mapOf("wordfreq" to "rank-based"), dictionary::startsOf)

    private suspend fun read(sentence: String) = reader().read(sentence)

    private suspend fun words(sentence: String, vararg order: String): List<SentenceWord> =
        reader(*order).read(sentence).sections.flatMap { it.divisions.first() }
}

/** A few words in the form lookups give them, the longest first. */
private class FakeDictionary {
    private class Word(val text: String, val reading: String, val glossaries: MutableList<Glossary>, val rank: Int?)

    private val words = mutableListOf<Word>()
    var frequencies = true
    var levels = false

    fun word(text: String, reading: String, meaning: String, rank: Int?) {
        words += Word(text, reading, mutableListOf(Glossary("CC-CEDICT", cedict("[\"$meaning\"]"))), rank)
    }

    /** A meaning of the second dictionary for a word that is here already. */
    fun second(text: String, meaning: String) {
        words.first { it.text == text }.glossaries += Glossary("Wikizionario", "[\"$meaning\"]")
    }

    fun startsOf(text: String): List<LookupResult> = words
        .filter { text.startsWith(it.text) }
        .sortedByDescending { it.text.length }
        .map { word ->
            val groups = buildList {
                if (levels) add(FrequencyGroup("HSK", listOf(FrequencyValue(1 + word.text.length % 2))))
                if (frequencies && word.rank != null) add(FrequencyGroup("wordfreq", listOf(FrequencyValue(word.rank))))
            }
            LookupResult(word.text, word.text, term = TermEntry(word.text, word.reading, glossaries = word.glossaries.toList(), frequencies = groups))
        }
}
