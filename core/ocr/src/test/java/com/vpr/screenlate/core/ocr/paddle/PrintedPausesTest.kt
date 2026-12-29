package com.vpr.screenlate.core.ocr.paddle

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.geometry.Box
import org.junit.Test

class PrintedPausesTest {
    private val dictionary = PaddlePipeline.dictionary("大伯不能就这样完了每个字都分开走来吧他买，!".map { it.toString() } + listOf("O", "K", "3"))

    /**
     * The recognizer's output for [text]: a character at its step, blanks between. A digit after a character is how
     * many steps further the next one is (4 without one); after "?" the space has that many tenths of the probability
     * in the gap, where the blank still wins.
     */
    private fun output(vararg characters: Triple<String, Int, Float>): Tensor {
        val classes = dictionary.size
        val steps = characters.sumOf { it.second } + 4
        val data = FloatArray(steps * classes)
        fun set(step: Int, character: String, probability: Float) {
            data[step * classes] = 1f - probability
            data[step * classes + dictionary.indexOf(character)] = probability
        }
        for (step in 0 until steps) data[step * classes] = 1f
        var at = 2
        for ((character, advance, space) in characters) {
            set(at, character, 0.9f)
            if (space > 0f) set(at + advance / 2, " ", space)
            at += advance
        }
        return Tensor(data, intArrayOf(1, steps, classes))
    }

    private fun read(vararg characters: Triple<String, Int, Float>): String {
        val output = output(*characters)
        return PrintedPauses.restore(TextRecognition.decode(output, dictionary), output).characters.joinToString("")
    }

    /** [text] with every character 4 steps from the next, but [advance] steps and [space] after [pauses]. */
    private fun line(text: String, pauses: String = "", advance: Int = 4, space: Float = 0f, usual: Int = 4) =
        text.map { if (it in pauses) Triple(it.toString(), advance, space) else Triple(it.toString(), usual, 0f) }.toTypedArray()

    @Test
    fun `a space the recognizer nearly read is there`() {
        assertThat(read(*line("大伯不能就这样完了", pauses = "伯", advance = 5, space = 0.3f))).isEqualTo("大伯 不能就这样完了")
        // One it read stays, and no other is added next to it.
        assertThat(read(*line("大伯不能就这样完了", pauses = "伯", advance = 5, space = 0.8f))).isEqualTo("大伯 不能就这样完了")
    }

    @Test
    fun `a gap much wider than the others is a space`() {
        assertThat(read(*line("大伯不能就这样完了", pauses = "伯", advance = 7))).isEqualTo("大伯 不能就这样完了")
    }

    @Test
    fun `without either the line stays as it was read`() {
        val plain = output(*line("大伯不能就这样完了"))
        val decoded = TextRecognition.decode(plain, dictionary)
        assertThat(PrintedPauses.restore(decoded, plain)).isSameInstanceAs(decoded)
        // The recognizer places a character up to a step off.
        assertThat(read(*line("大伯不能就这样完了", pauses = "伯样", advance = 5))).isEqualTo("大伯不能就这样完了")
        assertThat(read(*line("大伯不能就这样完了", pauses = "伯", advance = 5, space = 0.05f))).isEqualTo("大伯不能就这样完了")
    }

    @Test
    fun `letters set apart have no pauses`() {
        assertThat(read(*line("每个字都分开", usual = 8))).isEqualTo("每个字都分开")
        assertThat(read(*line("每个字都分开", pauses = "每个字都分", advance = 8, space = 0.2f, usual = 8))).isEqualTo("每个字都分开")
        // Two characters do not tell how far apart the line's are.
        assertThat(read(*line("走吧", pauses = "走", advance = 9, space = 0.2f))).isEqualTo("走吧")
    }

    @Test
    fun `punctuation, latin letters and digits keep the spaces that were read`() {
        assertThat(read(*line("大伯，不能就这样", pauses = "，", advance = 9, space = 0.3f))).isEqualTo("大伯，不能就这样")
        assertThat(read(*line("他买OK吧不能", pauses = "买K", advance = 9, space = 0.3f))).isEqualTo("他买OK吧不能")
        assertThat(read(*line("他买OK吧不能", pauses = "买", advance = 6, space = 0.8f))).isEqualTo("他买 OK吧不能")
    }

    @Test
    fun `the words around a pause end halfway to it`() {
        val output = output(*line("大伯不能就这样完了", pauses = "伯", advance = 6, space = 0.3f))
        val decoded = PrintedPauses.restore(TextRecognition.decode(output, dictionary), output)
        val width = output.shape[1] * 8f
        val words = TextRecognition.words(decoded, OrientedBox(0f, 0f, 1f, 0f, width, 48f), 1f, Box(0f, 0f, width, 48f))
        assertThat(words.map { it.text to it.separator }).containsExactly("大伯" to " ", "不能就这样完了" to "").inOrder()
        assertThat(words[0].box.right).isLessThan(words[1].box.left)
        assertThat(words[1].characterBoxes!!.first().left).isEqualTo(words[1].box.left)
    }
}
