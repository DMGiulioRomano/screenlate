package com.vpr.screenlate.overlay.wholesentence

import com.vpr.screenlate.core.anki.note.Sentence
import com.vpr.screenlate.core.anki.note.SentenceSegments
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.ocr.OcrEngineType
import com.vpr.screenlate.core.ocr.OcrLine
import com.vpr.screenlate.core.ocr.TextLayout
import com.vpr.screenlate.core.ocr.TextPosition
import kotlin.math.abs

/**
 * The sentence around a word where it goes on in lines that were recognized as paragraphs of their own.
 *
 * The lines of a paragraph, and the columns of vertical text, are joined already ([TextLayout]). Centred lines of
 * different lengths are not, as neither of their edges meets: subtitles and the horizontal text of speech balloons.
 * They are joined here when they are of one block and none of them ends the sentence. Notes keep the sentence of the
 * paragraph.
 */
internal object BrokenSentence {
    fun around(layout: TextLayout, position: TextPosition, matchedCodePoints: Int, language: Language): String {
        val (paragraph, start) = layout.paragraphText(position)
        val length = layout.textFrom(position, matchedCodePoints).length
        val paragraphs = layout.readingParagraphs.indices.toList()
        val used = mutableSetOf(position.paragraphIndex)
        var text = paragraph
        var offset = start
        var first = position.paragraphIndex
        while (true) {
            first = paragraphs.filter { it !in used }.mapNotNull { other -> layout.gap(other, first)?.let { other to it } }.nearest() ?: break
            used += first
            val joined = SentenceSegments.joinParagraphs(layout.text(first), text, language)
            offset += joined.length - text.length
            text = joined
        }
        var last = position.paragraphIndex
        while (true) {
            last = paragraphs.filter { it !in used }.mapNotNull { other -> layout.gap(last, other)?.let { other to it } }.nearest() ?: break
            used += last
            text = SentenceSegments.joinParagraphs(text, layout.text(last), language)
        }
        return Sentence.extract(text, offset, length, language).text
    }

    private fun List<Pair<Int, Float>>.nearest(): Int? = minByOrNull { it.second }?.first

    private fun TextLayout.text(paragraph: Int): String = paragraphs[paragraph].joinToString("") { it.text }

    /** The space between two paragraphs in pixels when [next] goes on under [paragraph] in the same block, else null. */
    private fun TextLayout.gap(paragraph: Int, next: Int): Float? {
        val a = readingParagraphs[paragraph]
        val b = readingParagraphs[next]
        // An app's text is whole in its node; the texts of two nodes are different things.
        if (listOf(a, b).any { (it.engine ?: page.engine) == OcrEngineType.ACCESSIBILITY }) return null
        val above = a.lines.lastOrNull() ?: return null
        val below = b.lines.firstOrNull() ?: return null
        if (above.vertical || below.vertical || !above.isChinese() || !below.isChinese()) return null
        val size = minOf(above.box.height, below.box.height)
        if (size < maxOf(above.box.height, below.box.height) * MIN_SIZE_RATIO) return null
        if (below.box.centerY <= above.box.centerY || abs(above.box.centerX - below.box.centerX) > size * MAX_CENTER_SHIFT) return null
        return (below.box.top - above.box.bottom).takeIf { it in -size * MAX_OVERLAP..size * MAX_GAP }
    }

    /** A subtitle's second line may be its translation. */
    private fun OcrLine.isChinese(): Boolean = ChineseText.hasHan(text)

    // In text sizes; the first, third and fourth are those of lines of one paragraph (PaddleParagraphs).
    private const val MIN_SIZE_RATIO = 0.7f
    private const val MAX_CENTER_SHIFT = 0.75f
    private const val MAX_OVERLAP = 0.2f
    private const val MAX_GAP = 0.6f
}
