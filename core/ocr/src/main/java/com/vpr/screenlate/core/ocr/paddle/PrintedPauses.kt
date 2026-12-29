package com.vpr.screenlate.core.ocr.paddle

import kotlin.math.roundToInt

/**
 * The spaces between Chinese characters that PP-OCR sees and does not read. Chinese has none between words; subtitles
 * have them for commas (大伯 不能就这样完了), and one narrower than a character often loses to CTC's blank.
 *
 * Measured with PP-OCRv6 on generated subtitles in five fonts: of the spaces 0.3 characters wide it read a third, and
 * this finds 9 of 10; none was found among 17,000 pairs of characters without one, letters set apart, vertical columns
 * and noisy pictures included. There the probability of a space is close to zero: the recognizer tells a pause from
 * letters set apart by itself.
 */
internal object PrintedPauses {
    /** [line] with those spaces, each halfway between its characters; [output] is what [line] was decoded from. */
    fun restore(line: DecodedLine, output: Tensor): DecodedLine {
        val steps = output.shape[1]
        val at = line.positions.map { (it * steps - 0.5f).roundToInt() }
        val characters = line.characters.indices.filter { line.characters[it].isNotBlank() }
        val pairs = characters.zipWithNext().filter { (a, b) -> isHan(line.characters[a]) && isHan(line.characters[b]) }
        if (pairs.isEmpty()) return line
        val usual = median(pairs.map { (a, b) -> at[b] - at[a] })
        val pauses = pairs.filter { (a, b) ->
            val gap = at[b] - at[a]
            // A space that was read is a character of its own between the two.
            b == a + 1 && (gap >= usual * WIDE_GAP || gap >= usual * MIN_GAP && spaceProbability(output, at[a], at[b]) > MIN_PROBABILITY)
        }.mapTo(HashSet()) { it.first }
        if (pauses.isEmpty()) return line
        val texts = ArrayList<String>()
        val positions = ArrayList<Float>()
        for (index in line.characters.indices) {
            texts += line.characters[index]
            positions += line.positions[index]
            if (index in pauses) {
                texts += " "
                positions += (line.positions[index] + line.positions[index + 1]) / 2
            }
        }
        return line.copy(characters = texts, positions = positions)
    }

    /** The highest probability of a space, the last class, at the steps between [from] and [to]. */
    private fun spaceProbability(output: Tensor, from: Int, to: Int): Float {
        val classes = output.shape[2]
        return (from + 1 until to).maxOfOrNull { step -> output.data[(step + 1) * classes - 1] } ?: 0f
    }

    private fun median(values: List<Int>): Float {
        val sorted = values.sorted()
        return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2f
    }

    private fun isHan(character: String): Boolean = Character.UnicodeScript.of(character.codePointAt(0)) == Character.UnicodeScript.HAN

    /** Without a pause the probability stays under 0.001 almost everywhere. */
    private const val MIN_PROBABILITY = 0.1f

    // From one character's middle to the next one's, to the line's median. The recognizer places a character up to a
    // step off, which makes 1.25 of a gap without a space.
    private const val MIN_GAP = 1.1f
    private const val WIDE_GAP = 1.5f
}
