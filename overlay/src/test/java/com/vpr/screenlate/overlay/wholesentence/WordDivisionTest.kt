package com.vpr.screenlate.overlay.wholesentence

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The ranks are close to those of wordfreq's Chinese list. */
class WordDivisionTest {
    private val ranks = mapOf(
        "研究" to 219, "研究生" to 3609, "生命" to 746, "命" to 2142, "生" to 627, "他" to 13, "在" to 3,
        "把" to 64, "手" to 684, "把手" to 14_979, "手机" to 474, "机" to 1159, "坏" to 1522, "了" to 4, "坏了" to null,
        "从" to 52, "中" to 15, "从中" to 4693, "中学" to 1267, "学到" to 5624, "到" to 27, "学" to 509,
        "画蛇添足" to null, "画" to 1543, "蛇" to 4107, "添" to 9047, "足" to 3363, "有" to 7, "人" to 9,
    )

    @Test
    fun `frequencies beat the longest word`() {
        assertThat(best("他在研究生命")).isEqualTo("他|在|研究|生命")
        assertThat(best("他把手机坏了")).startsWith("他|把|手机|")
    }

    @Test
    fun `a likely other division is kept, the likelier first`() {
        assertThat(divided("他在研究生命")).containsExactly("他|在", "研究|生命 / 研究生|命").inOrder()
        assertThat(divided("从中学到")).containsExactly("从|中学|到 / 从中|学到 / 从|中|学到 / 从中|学|到").inOrder()
    }

    @Test
    fun `a word and its parts are two divisions as well`() {
        assertThat(divided("把手坏")).containsExactly("把手 / 把|手", "坏").inOrder()
    }

    @Test
    fun `an unlisted expression stays whole`() {
        assertThat(divided("他画蛇添足了")).containsExactly("他|画蛇添足|了")
    }

    @Test
    fun `characters without a word and other text stay alone`() {
        assertThat(best("有𠮷人，3人")).isEqualTo("有|𠮷|人|，|3|人")
        assertThat(WordDivision.divide("", emptyList())).isEmpty()
        assertThat(best("囧")).isEqualTo("囧")
    }

    @Test
    fun `the words within an expression leave out the expression itself`() {
        val text = "他画蛇添足了"
        assertThat(WordDivision.within(text, words(text), 1, 5).joinToString()).isEqualTo("1, 2, 3, 4, 5")
    }

    private fun words(text: String): List<PlacedWord> = text.indices.flatMap { start ->
        (start + 1..text.length).mapNotNull { end ->
            val word = text.substring(start, end)
            if (word in ranks) PlacedWord(start, end, ranks[word]) else null
        }
    }

    private fun best(text: String) = WordDivision.divide(text, words(text))
        .joinToString("|") { text.pieces(it.divisions.first()) }

    private fun divided(text: String) = WordDivision.divide(text, words(text))
        .map { stretch -> stretch.divisions.joinToString(" / ") { text.pieces(it) } }

    private fun String.pieces(places: List<Int>) = places.zipWithNext().joinToString("|") { (start, end) -> substring(start, end) }
}
