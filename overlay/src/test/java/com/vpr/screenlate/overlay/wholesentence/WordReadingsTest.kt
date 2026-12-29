package com.vpr.screenlate.overlay.wholesentence

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.language.ChineseSupport
import com.vpr.screenlate.dictionary.api.model.Glossary
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.model.TermEntry
import org.junit.Test

class WordReadingsTest {
    private val readings = WordReadings(ChineseSupport)

    @Test
    fun `得 follows a verb, or is one`() {
        val de = word("得", "dé" to 12, "de" to 1, "děi" to 4)
        assertThat(de(verb("跑"), other("很"))).isEqualTo("de")
        assertThat(de(other("高兴"), verb("跳"))).isEqualTo("de")
        assertThat(de(other("我们"), verb("走"))).isEqualTo("děi")
        assertThat(de(other("他"), other("了"))).isEqualTo("dé")
        assertThat(de(null, verb("走"))).isEqualTo("děi")
    }

    @Test
    fun `得 means must before an adverb and its verb too`() {
        val de = word("得", "dé" to 12, "de" to 1, "děi" to 4)
        // 你得好好想想, 我得先走, 他得马上去, 我得把门关上, 你得跟他说: what follows cannot be had.
        for (after in listOf("好好", "先", "马上", "馬上", "赶紧", "把", "跟", "在", "休息")) {
            for (before in listOf("你", "妳", "他们")) assertThat(de(other(before), other(after))).isEqualTo("děi")
        }
        // 你得早点来, 我得多想想; CC-CEDICT's 早点 is "breakfast".
        for (after in listOf("早点", "早點", "多", "快", "一起")) {
            assertThat(de(other("你"), other(after, verb("来")))).isEqualTo("děi")
            assertThat(de(other("你"), other(after, other("先", verb("来"))))).isEqualTo("děi")
            assertThat(de(other("你"), other(after))).isEqualTo("dé")
            assertThat(de(other("你"), other(after, other("了")))).isEqualTo("dé")
        }
        // 我得了奖, 他得第一名.
        assertThat(de(other("我"), verb("了", other("奖")))).isEqualTo("dé")
        assertThat(de(other("他"), other("第一", verb("名")))).isEqualTo("dé")
        // 跑得很快, 他长得很高, 起得早来得快, 做得好好的.
        assertThat(de(verb("跑"), other("很", other("快")))).isEqualTo("de")
        assertThat(de(other("长"), other("很", other("高")))).isEqualTo("de")
        for (after in listOf("早", "快", "好好", "多")) assertThat(de(verb("起"), other(after, verb("来")))).isEqualTo("de")
    }

    @Test
    fun `particles need a word before them`() {
        assertThat(word("着", "zhāo" to 5, "zháo" to 10, "zhe" to 2, "zhuó" to 5)(verb("看"), null)).isEqualTo("zhe")
        assertThat(word("吧", "bā" to 4, "ba" to 4)(verb("走"), null)).isEqualTo("ba")
        assertThat(word("啊", "à" to 5, "ā" to 3, "a" to 1)(null, null)).isEqualTo("ā")
        assertThat(word("了", "le" to 3, "liǎo" to 5)(verb("来"), null)).isEqualTo("le")
        assertThat(word("了", "le" to 3, "liǎo" to 5)(other("不"), null)).isEqualTo("liǎo")
        assertThat(word("了", "le" to 3, "liǎo" to 5)(verb("得"), null)).isEqualTo("le")
    }

    @Test
    fun `the words around decide 过, 地, 只, 长 and 还`() {
        val guo = word("过", "Guō" to 0, "guò" to 8, "guo" to 1)
        assertThat(guo(verb("吃"), other("饭"))).isEqualTo("guo")
        assertThat(guo(other("他"), other("马路"))).isEqualTo("guò")
        val de = word("地", "de" to 2, "dì" to 6)
        assertThat(de(other("慢慢"), verb("走"))).isEqualTo("de")
        assertThat(de(other("块"), other("面积"))).isEqualTo("dì")
        val zhi = word("只", "zhī" to 1, "zhǐ" to 5)
        assertThat(zhi(other("三"), other("猫"))).isEqualTo("zhī")
        assertThat(zhi(other("我"), verb("有"))).isEqualTo("zhǐ")
        val chang = word("长", "cháng" to 6, "zhǎng" to 9)
        assertThat(chang(other("很"), null)).isEqualTo("cháng")
        assertThat(chang(other("草"), other("得"))).isEqualTo("zhǎng")
        val hai = word("还", "Huán" to 0, "hái" to 5, "huán" to 5)
        assertThat(hai(other("我"), verb("想"))).isEqualTo("hái")
        assertThat(hai(other("我"), other("钱"))).isEqualTo("huán")
        assertThat(hai(other("行长"), other("了"))).isEqualTo("huán")
        assertThat(hai(other("我"), verb("了解"))).isEqualTo("hái")
    }

    @Test
    fun `a name is the last choice, the reading with more meanings the first`() {
        assertThat(word("行", "háng" to 1, "xíng" to 5)(null, null)).isEqualTo("xíng")
        assertThat(word("和", "Hé" to 3, "hé" to 2)(null, null)).isEqualTo("hé")
        assertThat(word("相", "Xiāng" to 1, "xiāng" to 1, "xiàng" to 4)(null, null)).isEqualTo("xiāng")
        assertThat(word("李", "Lǐ" to 0)(null, null)).isEqualTo("Lǐ")
    }

    @Test
    fun `the last syllable loses its tone where the dictionary has both`() {
        assertThat(word("东西", "dōngxī" to 1, "dōngxi" to 4)(null, null)).isEqualTo("dōngxi")
        assertThat(word("故事", "gùshì" to 1, "gùshi" to 1)(null, null)).isEqualTo("gùshi")
        assertThat(word("精神", "jīngshén" to 9, "jīngshen" to 3)(null, null)).isEqualTo("jīngshén")
        // Another reading, not the same one said lightly.
        assertThat(word("片子", "piānzǐ" to 1, "piànzi" to 1)(null, null)).isEqualTo("piānzǐ")
    }

    @Test
    fun `the usual reading, however a dictionary spells it`() {
        assertThat(word("教授", "jiāoshòu" to 1, "jiào shòu" to 1)(null, null)).isEqualTo("jiào shòu")
        assertThat(word("没", "mò" to 5, "méi" to 1)(null, null)).isEqualTo("méi")
        assertThat(word("藏", "zàng" to 3, "cáng" to 2)(null, null)).isEqualTo("cáng")
        assertThat(word("喝", "hē" to 1, "hè" to 2)(null, null)).isEqualTo("hē")
        // A name far more often than a word.
        assertThat(word("冯", "Féng" to 1, "píng" to 2)(null, null)).isEqualTo("Féng")
        // Not among the dictionary's readings.
        assertThat(word("没", "mò" to 5, "mú" to 1)(null, null)).isEqualTo("mò")
    }

    private fun word(text: String, vararg meanings: Pair<String, Int>): (NextWord?, NextWord?) -> String {
        val given = meanings.map { (reading, count) ->
            val glossary = Glossary("CC-CEDICT", cedict(*Array(count) { "[\"meaning $it\"]" }))
            WordReading(LookupResult(text, text, term = TermEntry(text, reading)), Definitions(listOf(glossary)))
        }
        return { before, after -> readings.choose(text, given, before, after).reading }
    }

    private fun verb(text: String, next: NextWord? = null) = NextWord(text, { next }) { true }

    private fun other(text: String, next: NextWord? = null) = NextWord(text, { next }) { false }
}
