package com.vpr.screenlate.overlay.wholesentence

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.language.ChineseSupport
import kotlinx.coroutines.test.runTest
import org.junit.Test

class WordAroundTest {
    /** With the ranks of wordfreq. */
    private val dictionary = FakeDictionary().apply {
        word("我", "wǒ", "I", 5)
        word("不", "bù", "not", 9)
        word("谁", "shéi", "who", 151)
        word("牺牲", "xīshēng", "to sacrifice", 2215)
        word("牺", "xī", "sacrificial animal", 57_268)
        word("牲", "shēng", "domestic animal", 27_670)
        word("正规", "zhèngguī", "regular", 5199)
        word("公司", "gōngsī", "company", 101)
        word("公", "gōng", "public", 2319)
        word("司", "sī", "department", 3183)
        word("研究", "yánjiū", "to study", 230)
        word("研究生", "yánjiūshēng", "graduate student", 3634)
        word("究", "jiū", "after all", 14_166)
        word("生命", "shēngmìng", "life", 763)
        word("生", "shēng", "to be born", 644)
        word("命", "mìng", "fate", 2164)
        word("把", "bǎ", "(particle)", 67)
        word("把门", "bǎmén", "to guard a gate", 18_790)
        word("门", "mén", "gate", 805)
        word("关", "guān", "to close", 938)
        word("关上", "guānshàng", "to close (a door)", 10_834)
        word("上", "shàng", "on", 24)
        word("T恤", "Txù", "T-shirt", null)
        word("恤", "xù", "sympathy", 9000)
    }
    private val asked = mutableListOf<String>()

    @Test
    fun `any character of a word but its first gives the word`() = runTest {
        assertThat(around("我不牺[牲]谁牺牲")).isEqualTo(2 to "牺牲")
        assertThat(around("我不牺牲谁牺[牲]")).isEqualTo(5 to "牺牲")
        assertThat(around("正规公[司]")).isEqualTo(2 to "公司")
        assertThat(around("他穿T[恤]")).isEqualTo(2 to "T恤")
    }

    @Test
    fun `the first character of a word and one that is a word give none`() = runTest {
        for (text in listOf("我不[牺]牲谁牺牲", "正规[公]司", "我[不]牺牲", "[我]不牺牲", "牺牲[谁]")) assertThat(around(text)).isNull()
    }

    @Test
    fun `where the text can be divided in two ways the likely one counts`() = runTest {
        assertThat(around("研[究]生命")).isEqualTo(0 to "研究")
        assertThat(around("研究[生]命")).isNull()
        assertThat(around("研究生[命]")).isEqualTo(2 to "生命")
        assertThat(around("研究[生]")).isEqualTo(0 to "研究生")
        assertThat(around("把门关[上]")).isEqualTo(2 to "关上")
        // Taken for "to guard a gate", as in the whole-sentence view; the words from 门 on come after it.
        assertThat(around("把[门]关上")).isEqualTo(0 to "把门")
    }

    @Test
    fun `the words that begin at the character stay after the word around it`() {
        for ((before, text) in listOf("牺" to "牲谁牺牲", "研究" to "生命", "把" to "门关上")) {
            val own = dictionary.startsOf(text)
            val word = dictionary.startsOf(before + text).first { it.matched.length > before.length }
            val shown = WordAround.first(listOf(word), own, before.length)
            assertThat(shown.first()).isEqualTo(word)
            assertThat(shown.drop(1).map { it.copy(start = 0) }).containsExactlyElementsIn(own).inOrder()
            assertThat(shown.drop(1).map { it.start }.distinct()).containsExactly(before.length)
            assertThat(WordAround.first(emptyList(), own, before.length).map { it.copy(start = 0) }).isEqualTo(own)
        }
    }

    @Test
    fun `without frequencies the longest word counts`() = runTest {
        dictionary.frequencies = false
        assertThat(around("研究[生]命")).isEqualTo(0 to "研究生")
        assertThat(around("我不牺[牲]谁")).isEqualTo(2 to "牺牲")
    }

    @Test
    fun `no word goes over punctuation or a space`() = runTest {
        for (text in listOf("牺 [牲]", "牺，[牲]", "牺。[牲]")) assertThat(around(text)).isNull()
    }

    @Test
    fun `a word its dictionaries only point to another from counts where it is a spelling of that one`() = runTest {
        dictionary.word("部", "bù", "ministry", 400)
        dictionary.word("份", "fèn", "share", 1000)
        dictionary.redirect("部份", "部分", "bùfen", "alternative", "part; share; section")
        assertThat(around("我不部[份]")).isEqualTo(2 to "部分")
        dictionary.word("河", "hé", "river", 900)
        dictionary.word("里", "lǐ", "in", 60)
        dictionary.redirect("河里", "合理", "hélǐ", "alternative", "reasonable")
        assertThat(around("我不河[里]")).isNull()
    }

    @Test
    fun `a word of the text before is looked up only as far back as words are long`() = runTest {
        assertThat(around("谁".repeat(40) + "[谁]" + "谁".repeat(40))).isNull()
        assertThat(asked.size).isAtMost(WholeSentenceReader.MAX_AROUND)
        asked.clear()
        assertThat(around("谁".repeat(40) + "牺[牲]" + "谁".repeat(40))).isEqualTo(40 to "牺牲")
        // Where no word goes on after the one found, nothing further is looked up than its last character.
        assertThat(asked.size).isAtMost(WholeSentenceReader.MAX_AROUND + 1)
    }

    @Test
    fun `moving on along a line looks up only what is new`() = runTest {
        val recent = RecentLookups()
        var looked = 0
        val reader = WholeSentenceReader(ChineseSupport, listOf("CC-CEDICT"), mapOf("wordfreq" to "rank-based")) { text ->
            recent.of(text) { looked++; dictionary.startsOf(text) }
        }
        val line = "我不牺牲谁牺牲把门关上研究生命正规公司谁不牺牲"
        for (at in line.indices) reader.wordAround(line, at)
        // Each place of the line once.
        assertThat(looked).isAtMost(line.length)
        recent.clear()
        looked = 0
        reader.wordAround(line, 3)
        assertThat(looked).isAtLeast(3)
    }

    /** The start and the headword of the word around the character in brackets. */
    private suspend fun around(marked: String): Pair<Int, String>? {
        val at = marked.indexOf('[')
        val text = marked.filterNot { it in "[]" }
        val reader = WholeSentenceReader(ChineseSupport, listOf("CC-CEDICT"), mapOf("wordfreq" to "rank-based")) {
            asked += it
            dictionary.startsOf(it)
        }
        return reader.wordAround(text, at).firstOrNull()?.let { it.start to it.term.expression }
    }
}
