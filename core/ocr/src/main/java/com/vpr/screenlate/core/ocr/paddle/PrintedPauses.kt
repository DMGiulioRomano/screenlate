package com.vpr.screenlate.core.ocr.paddle

import kotlin.math.roundToInt

/**
 * The spaces between Chinese characters that PP-OCR sees and does not read. Chinese has none between words; subtitles
 * have them for commas (大伯 不能就这样完了), and one narrower than a character often loses to CTC's blank.
 *
 * Measured with PP-OCRv6 on generated pictures. In clean subtitles in five fonts it read a third of the spaces 0.3
 * characters wide, and this finds nearly all. In bold ones with an outline, on photographs compressed as H.264 at 360p
 * to 720p and enlarged, with spaces 0.22 to 0.3 wide, it read hardly any, and this finds two of three. None was found
 * among 63,000 pairs of characters without one in lines that were read right, letters set apart and vertical columns
 * included. A real video is harder than either: with [MIN_PROBABILITY] at 0.1, which found 38% of the compressed ones,
 * 2 of 7 were found on a phone.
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
        val probabilities = pairs.map { (a, b) -> spaceProbability(output, at[a], at[b]) }
        val least = maxOf(MIN_PROBABILITY, probabilities.sorted()[(pairs.size - 1) / 2] * MIN_RISE)
        val pauses = pairs.filterIndexed { index, (a, b) ->
            val gap = at[b] - at[a]
            val wide = gap >= usual * WIDE_GAP && gap >= usual + WIDE_STEPS
            // A space that was read is a character of its own between the two.
            b == a + 1 && (wide || gap >= usual * MIN_GAP && probabilities[index] > least)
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

    /**
     * Without a pause the probability stays under 0.001 almost everywhere, and in a gap wider than usual it was 0.018 at
     * most. Half of the pauses that 0.1 missed in compressed pictures had 0.024 or less.
     */
    private const val MIN_PROBABILITY = 0.02f

    /** To the line's median: letters set apart have a raised probability everywhere, up to 5 times that. */
    private const val MIN_RISE = 30f

    // From one character's middle to the next one's, to the line's median. The recognizer places a character up to a
    // step off, which makes 1.25 of a gap without a space, and more where a character has two steps.
    private const val MIN_GAP = 1.15f
    private const val WIDE_GAP = 1.5f
    private const val WIDE_STEPS = 2
}
