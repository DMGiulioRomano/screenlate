package com.vpr.screenlate.overlay.wholesentence

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.language.ChineseSupport
import com.vpr.screenlate.dictionary.api.model.FrequencyGroup
import com.vpr.screenlate.dictionary.api.model.FrequencyValue
import com.vpr.screenlate.dictionary.api.model.Glossary
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.model.TermEntry
import com.vpr.screenlate.dictionary.api.model.Transform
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
    fun `no word goes over a space`() = runTest {
        dictionary.word("生的", "shēngde", "raw", 100)
        assertThat(words("他在研究 生命").map { it.text }).containsExactly("他", "在", "研究", " ", "生命").inOrder()
        assertThat(words("我在研究生 的行长").map { it.text }).containsExactly("我", "在", "研究生", " ", "的", "行长").inOrder()
    }

    /** Rows of Wiktionary's: a lookup of 在 gives the entry of 再 too, which CC-CEDICT says more about. */
    private fun commonWordsWithRedirects() = dictionary.apply {
        word("能", "néng", "can", 48)
        word("但", "dàn", "but", 41)
        word("也", "yě", "also", 10)
        word("等", "děng", "to wait for", 40)
        word("这", "zhè", "this", 14)
        word("高", "gāo", "high", 190)
        word("钱", "qián", "money", 205)
        word("吗", "ma", "(question particle)", 24)
        word("你", "nǐ", "you", 11)
        word("大事", "dàshì", "major event", 3000)
        word("骑", "qí", "to ride", 2500)
        word("马上", "mǎshàng", "at once", 500)
        word("得", "de", "(particle)", 60)
        word("得", "dé", "to obtain", 60)
        word("还", "hái", "still", 35)
        word("还", "huán", "to pay back", 35)
        redirect("在", "再", "zài", "misspelling", "again; once more", "re-", "second")
        redirect("有", "又", "yòu", "alt-of", "(once) again", "also", "both")
        redirect("能", "台", "tái", "alternative", "(classical) you (in letters)", "platform", "stage")
        redirect("但", "爾", "ěr", "alternative", "thus", "so", "you")
        redirect("也", "猶", "yóu", "alternative", "as if", "still", "yet")
        redirect("等", "兜", "dōu", "alternative", "pocket", "to wrap up", "bag")
        redirect("这", "遮", "zhē", "alternative Simplified-Chinese", "to cover up", "to screen", "to hide")
        redirect("高", "懸", "xuán", "alternative", "to hang or suspend", "to worry", "unresolved")
        redirect("钱", "鈿", "diàn", "alternative Simplified-Chinese", "to inlay with gold", "ancient inlaid ornament", "coin")
        redirect("还", "猶", "yóu", "alternative Simplified-Chinese", "as if", "still", "yet")
    }

    @Test
    fun `a word is not taken for another one its dictionaries point to`() = runTest {
        commonWordsWithRedirects()
        for ((sentence, readings) in listOf(
            "他长得很高，银行行长还了钱。" to "tā zhǎng de hěn gāo yínháng hángzhǎng huán le qián",
            "你能有大事吗，但也等这" to "nǐ néng yǒu dàshì ma dàn yě děng zhè",
            "他骑在马上。" to "tā qí zài mǎshàng",
        )) {
            val words = words(sentence).filter { it.reading != null }
            assertThat(words.map { it.reading }).containsExactlyElementsIn(readings.split(' ')).inOrder()
            assertThat(words.map { it.expression }).isEqualTo(words.map { it.text })
        }
        assertThat(words("你能在这等").map { it.meaning }).containsExactly("you", "can", "at", "this", "to wait for").inOrder()
    }

    @Test
    fun `the reading that means must depends on more words than the next one`() = runTest {
        commonWordsWithRedirects()
        dictionary.word("得", "děi", "to have to", 60)
        dictionary.word("好好", "hǎohǎo", "well", 1582)
        dictionary.word("想想", "xiǎngxiǎng", "to think about it", 3000)
        dictionary.word("早点", "zǎodiǎn", "breakfast", 3300)
        dictionary.word("来", "lái", "to come", 30)
        dictionary.word("奖", "jiǎng", "prize", 2700)
        dictionary.word("跑", "pǎo", "to run", 800)
        dictionary.word("快", "kuài", "fast", 200)
        for ((sentence, reading) in mapOf("你得好好想想" to "děi", "你得早点来" to "děi", "我得了奖" to "dé", "跑得很快" to "de", "他长得很高" to "de")) {
            assertThat(words(sentence).single { it.text == "得" }.reading).isEqualTo(reading)
        }
    }

    @Test
    fun `a word that is a surname too is read and explained as the word`() = runTest {
        commonWordsWithRedirects()
        dictionary.surname("能", "Néng", "surname Neng")
        dictionary.surname("还", "Huán", "surname Huan")
        dictionary.surname("高", "Gāo", "surname Gao")
        dictionary.surname("钱", "Qián", "surname Qian")
        val words = words("你能还钱").associateBy { it.text }
        assertThat(words.getValue("能")).isEqualTo(SentenceWord("能", "能", "néng", "can"))
        assertThat(words.getValue("还")).isEqualTo(SentenceWord("还", "还", "huán", "to pay back"))
        assertThat(words.getValue("钱")).isEqualTo(SentenceWord("钱", "钱", "qián", "money"))
        dictionary.word("李", "Lǐ", "surname Li", 300)
        dictionary.word("北京", "Běijīng", "Beijing", 200)
        assertThat(words("李在北京").map { it.reading }).containsExactly("Lǐ", "zài", "Běijīng").inOrder()
    }

    @Test
    fun `a word of a later dictionary comes before a redirect to a word of the first`() = runTest {
        dictionary.only("Wikizionario", "囧", "jiǒng", "imbarazzato")
        dictionary.redirect("囧", "冏", "jiǒng", "alternative", "bright", "velvetleaf")
        val word = words("囧", "CC-CEDICT", "Wikizionario").single()
        assertThat(word).isEqualTo(SentenceWord("囧", "囧", "jiǒng", "imbarazzato"))
    }

    @Test
    fun `a word found in the other script is the word itself`() = runTest {
        // What a lookup with the script fixed gives: no row points from one word to another.
        dictionary.otherScript("图书馆", "圖書館", "túshūguǎn", "library")
        dictionary.redirect("图书馆", "書館", "shūguǎn", "alternative", "teahouse", "private school")
        assertThat(words("图书馆").single()).isEqualTo(SentenceWord("图书馆", "圖書館", "túshūguǎn", "library"))
    }

    @Test
    fun `another spelling of a word shows that word where it has no entry of its own`() = runTest {
        dictionary.word("部", "bù", "ministry", 400)
        dictionary.word("份", "fèn", "share", 1000)
        dictionary.redirect("部份", "部分", "bùfen", "alternative", "part; share; section")
        val word = words("他的部份").last()
        assertThat(word).isEqualTo(SentenceWord("部份", "部分", "bùfen", "part; share; section"))
        dictionary.redirect("𠮷", "吉", "jí", "alternative", "lucky")
        assertThat(words("𠮷").single()).isEqualTo(SentenceWord("𠮷", "吉", "jí", "lucky"))
    }

    @Test
    fun `a word its dictionary gives no reading for is read by its characters`() = runTest {
        dictionary.apply {
            word("看", "kàn", "to see", 66)
            word("着", "zháo", "to touch", 40)
            word("着", "zhe", "(aspect particle)", 40)
            only("Wikizionario", "看着", "看着", "guardando", rank = 900)
            only("Wikizionario", "囧", "囧", "imbarazzato")
        }
        assertThat(words("他看着我").map { it.reading }).containsExactly("tā", "kànzhe", "wǒ").inOrder()
        assertThat(words("囧").single()).isEqualTo(SentenceWord("囧", "囧", null, "imbarazzato"))
    }

    @Test
    fun `a redirect to a word that sounds or is written differently does not join two words`() = runTest {
        dictionary.apply {
            word("河", "hé", "river", 1500)
            word("里", "lǐ", "in", 60)
            word("抓", "zhuā", "to grab", 1800)
            word("鱼", "yú", "fish", 1300)
            word("不", "bù", "not", 8)
            word("爱", "ài", "to love", 250)
            redirect("河里", "合理", "hélǐ", "alternative Simplified-Chinese", "reasonable")
            redirect("抓鱼", "掠魚", "lüèyú", "alternative Simplified-Chinese", "to catch fish")
            redirect("不爱", "毋愛", "wúài", "alternative Simplified-Chinese", "to not want")
        }
        assertThat(words("他在河里抓鱼").map { it.text }).containsExactly("他", "在", "河", "里", "抓", "鱼").inOrder()
        assertThat(words("我不爱他").map { it.reading }).containsExactly("wǒ", "bù", "ài", "tā").inOrder()
        assertThat(read("他在河里抓鱼").sections.all { it.divisions.size == 1 }).isTrue()
    }

    @Test
    fun `a redirect lends a word neither its frequency nor its label`() = runTest {
        dictionary.apply {
            word("救", "jiù", "to save", 1200)
            word("救世", "jiùshì", "to save the world", 24_641)
            word("世界", "shìjiè", "world", 700)
            word("界", "jiè", "boundary", 3000)
            redirect("救世", "就是", "jiùshì", "alternative", "exactly (idiom)", "precisely", rank = 89)
        }
        assertThat(words("他救世界").map { it.text }).containsExactly("他", "救", "世界").inOrder()
        assertThat(words("救世").single()).isEqualTo(SentenceWord("救世", "救世", "jiùshì", "to save the world"))
    }

    @Test
    fun `a redirect does not decide the reading of the next word`() = runTest {
        dictionary.apply {
            word("看", "kàn", "to see", 66)
            word("过", "guò", "to cross", 75)
            word("过", "guo", "(experienced action marker)", 75)
            redirect("看", "睇", "dì", "alternative", "side glance", "glance", "look")
        }
        assertThat(words("他看过").map { it.reading }).containsExactly("tā", "kàn", "guo").inOrder()
    }

    @Test
    fun `an expression is found with its comma even where a redirect has it without`() = runTest {
        dictionary.redirect("说曹操曹操到", "说曹操曹操就到", "shuōCáoCāoCáoCāojiùdào", "alternative", "speak of the devil")
        val word = words("说曹操曹操到").single()
        assertThat(word.expression).isEqualTo("说曹操，曹操到")
        assertThat(word.reading).isEqualTo("shuōCáoCāo,CáoCāodào")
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

/** A few words in the form lookups give them, the longest first and those a redirect leads to last. */
internal class FakeDictionary {
    private class Word(
        val text: String,
        val reading: String,
        val glossaries: MutableList<Glossary>,
        val rank: Int?,
        val matched: String = text,
        val trace: List<Transform> = emptyList(),
    )

    private val words = mutableListOf<Word>()
    var frequencies = true
    var levels = false

    fun word(text: String, reading: String, meaning: String, rank: Int?) {
        words += Word(text, reading, mutableListOf(Glossary("CC-CEDICT", cedict("[\"$meaning\"]"))), rank)
    }

    /** The name that [text] is as well: CC-CEDICT gives it before the word. */
    fun surname(text: String, reading: String, meaning: String) {
        words.add(0, Word(text, reading, mutableListOf(Glossary("CC-CEDICT", cedict("[\"$meaning\"]"))), null))
    }

    /** A word that only [title] has. */
    fun only(title: String, text: String, reading: String, meaning: String, rank: Int? = null) {
        words += Word(text, reading, mutableListOf(Glossary(title, "[\"$meaning\"]")), rank)
    }

    /** A meaning of the second dictionary for a word that is here already. */
    fun second(text: String, meaning: String) {
        words.first { it.text == text }.glossaries += Glossary("Wikizionario", "[\"$meaning\"]")
    }

    /** [text] is found under its spelling in the other script. */
    fun otherScript(text: String, expression: String, reading: String, meaning: String) {
        words += Word(expression, reading, mutableListOf(Glossary("CC-CEDICT", cedict("[\"$meaning\"]"))), null, matched = text)
    }

    /** A form-of row with [tag] from [text] to [target], a word of the first dictionary. */
    fun redirect(text: String, target: String, reading: String, tag: String, vararg meanings: String, rank: Int? = 1000) {
        val content = cedict(*meanings.map { "[\"$it\"]" }.toTypedArray())
        words += Word(target, reading, mutableListOf(Glossary("CC-CEDICT", content)), rank, text, listOf(Transform(tag, form = true)))
    }

    fun startsOf(text: String): List<LookupResult> = words
        .filter { text.startsWith(it.matched) }
        .sortedWith(compareByDescending<Word> { it.matched.length }.thenBy { it.trace.size })
        .map { word ->
            val groups = buildList {
                if (levels) add(FrequencyGroup("HSK", listOf(FrequencyValue(1 + word.text.length % 2))))
                if (frequencies && word.rank != null) add(FrequencyGroup("wordfreq", listOf(FrequencyValue(word.rank))))
            }
            val term = TermEntry(word.text, word.reading, glossaries = word.glossaries.toList(), frequencies = groups)
            LookupResult(word.matched, word.text, trace = word.trace, term = term)
        }
}
