package com.vpr.screenlate.overlay.wholesentence

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.note.Sentence
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.geometry.Box
import com.vpr.screenlate.core.ocr.OcrEngineType
import com.vpr.screenlate.core.ocr.OcrLine
import com.vpr.screenlate.core.ocr.OcrPage
import com.vpr.screenlate.core.ocr.OcrParagraph
import com.vpr.screenlate.core.ocr.OcrWord
import com.vpr.screenlate.core.ocr.TextLayout
import com.vpr.screenlate.core.ocr.TextPosition
import com.vpr.screenlate.core.ocr.inLanguage
import org.junit.Test

class BrokenSentenceTest {
    @Test
    fun `a centred subtitle is one sentence from any of its lines`() {
        val lines = listOf(row("昨天晚上我在车站", 0), row("看见了你的哥哥", 1), row("和他的朋友", 2))
        for (index in lines.indices) assertThat(sentence(lines, index)).isEqualTo("昨天晚上我在车站看见了你的哥哥和他的朋友")
        // Whatever the order the lines were recognized in.
        assertThat(sentence(lines.reversed(), 0)).isEqualTo("昨天晚上我在车站看见了你的哥哥和他的朋友")
    }

    @Test
    fun `lines that end a sentence are not joined with the next one`() {
        val lines = listOf(row("你先走吧。", 0), row("我还要等一个人，", 1), row("他很快就来！真的", 2))
        assertThat(sentence(lines, 0)).isEqualTo("你先走吧。")
        assertThat(sentence(lines, 1)).isEqualTo("我还要等一个人，他很快就来！")
        assertThat(sentence(lines, 2)).isEqualTo("我还要等一个人，他很快就来！")
    }

    @Test
    fun `other blocks stay apart`() {
        val line = row("我们明天再说", 0)
        // Further down, beside, larger, in another language, and an app's own text.
        assertThat(sentence(listOf(line, row("新的一天", 2)), 0)).isEqualTo("我们明天再说")
        assertThat(sentence(listOf(line, row("新的一天开始", 1, center = 900f)), 0)).isEqualTo("我们明天再说")
        assertThat(sentence(listOf(line, row("新的一天", 1, height = 70f)), 0)).isEqualTo("我们明天再说")
        assertThat(sentence(listOf(line, row("We'll talk tomorrow", 1)), 0)).isEqualTo("我们明天再说")
        val nodes = listOf(line, row("新的一天", 1)).map { it.copy(engine = OcrEngineType.ACCESSIBILITY) }
        assertThat(sentence(nodes, 0)).isEqualTo("我们明天再说")
    }

    @Test
    fun `the columns of vertical text are one sentence, those of the next balloon another`() {
        fun column(text: String, right: Float, top: Float) = Box(right - 40f, top, right, top + 40f * text.length).let { box ->
            OcrParagraph(listOf(OcrLine(listOf(OcrWord(text, "", box)), box, vertical = true)))
        }
        val columns = listOf(column("你为什么不早", 800f, 100f), column("一点告诉我", 750f, 100f), column("因为我怕", 300f, 100f))
        assertThat(sentence(columns, 0)).isEqualTo("你为什么不早一点告诉我")
        val layout = TextLayout(page(columns))
        val other = layout.readingParagraphs.indexOfFirst { it.text.startsWith("因") }
        assertThat(BrokenSentence.around(layout, TextPosition(other, 0), 1, Language.CHINESE)).isEqualTo("因为我怕")
    }

    @Test
    fun `lines of one paragraph are one text already`() {
        val lines = listOf(row("我在研", 0), row("究生命的", 1)).map { it.lines.single() }
        assertThat(sentence(listOf(OcrParagraph(lines)), 0)).isEqualTo("我在研究生命的")
    }

    /** Both lines in one paragraph, as recognition gives them when their margins are close. */
    @Test
    fun `a translation above or below stays out of the sentence and of the notes`() {
        val chinese = "她以为这就结束了"
        val english = "She thinks this is over."
        for (lines in listOf(listOf(chinese, english), listOf(english, chinese))) {
            val layout = paragraph(*lines.toTypedArray())
            val aimed = layout.at("结束")
            assertThat(BrokenSentence.around(layout, aimed, 2, Language.CHINESE)).isEqualTo(chinese)
            assertThat(noteSentence(layout, aimed)).isEqualTo(chinese)
        }
        val two = paragraph("昨天晚上我在车站", "看见了你的哥哥", "Last night at the station", "I saw your brother")
        assertThat(BrokenSentence.around(two, two.at("哥哥"), 2, Language.CHINESE)).isEqualTo("昨天晚上我在车站看见了你的哥哥")
        assertThat(noteSentence(two, two.at("车站"))).isEqualTo("昨天晚上我在车站看见了你的哥哥")
    }

    @Test
    fun `latin words and numbers inside the sentence stay, on a line of their own too`() {
        for (lines in listOf(listOf("我用iPhone拍照"), listOf("我昨天买了一台", "iPhone 15 Pro", "然后就后悔了"), listOf("他出生在", "1998", "年的冬天"))) {
            val layout = paragraph(*lines.toTypedArray())
            val aimed = layout.at(lines.last().takeLast(2))
            assertThat(BrokenSentence.around(layout, aimed, 1, Language.CHINESE)).isEqualTo(lines.joinToString(""))
            assertThat(noteSentence(layout, aimed)).isEqualTo(lines.joinToString(""))
        }
    }

    /** Subtitles have a space for a comma; recognition gives the parts as words. */
    @Test
    fun `a space inside a line stays in the sentence and in the note`() {
        val box = Box(0f, 0f, 400f, 40f)
        fun line(vararg parts: String) = OcrLine(
            parts.mapIndexed { index, part -> OcrWord(part, if (index < parts.lastIndex) " " else "", box) }, box, vertical = false,
        )
        val layout = TextLayout(page(listOf(OcrParagraph(listOf(line("够了", "今晚的事", "不许传出去"))))))
        assertThat(BrokenSentence.around(layout, layout.at("今晚"), 2, Language.CHINESE)).isEqualTo("够了 今晚的事 不许传出去")
        assertThat(noteSentence(layout, layout.at("今晚"))).isEqualTo("够了 今晚的事 不许传出去")
    }

    private fun noteSentence(layout: TextLayout, position: TextPosition): String {
        val (text, start) = layout.paragraphText(position)
        return Sentence.extract(text, start, 1, Language.CHINESE).text
    }

    private fun TextLayout.at(part: String): TextPosition {
        val index = paragraphs.indexOfFirst { characters -> part in characters.joinToString("") { it.text } }
        return TextPosition(index, paragraphs[index].joinToString("") { it.text }.indexOf(part))
    }

    /** [lines] as one paragraph, then as a page in Chinese has them. */
    private fun paragraph(vararg lines: String): TextLayout {
        val rows = lines.mapIndexed { index, line -> row(line, index).lines.single() }
        return TextLayout(page(listOf(OcrParagraph(rows))).inLanguage(Language.CHINESE))
    }

    private fun sentence(paragraphs: List<OcrParagraph>, index: Int): String =
        BrokenSentence.around(TextLayout(page(paragraphs)), TextPosition(index, 1), 1, Language.CHINESE)

    private fun page(paragraphs: List<OcrParagraph>) = OcrPage(1000, 2000, paragraphs, OcrEngineType.DEVICE_MODEL)

    /** Text centred on [center], in the [row]th line of a block. */
    private fun row(text: String, row: Int, center: Float = 500f, height: Float = 40f): OcrParagraph {
        val half = text.length * height / 2
        val top = 100f + row * 50f
        val box = Box(center - half, top, center + half, top + height)
        return OcrParagraph(listOf(OcrLine(listOf(OcrWord(text, "", box)), box, vertical = false)))
    }
}
