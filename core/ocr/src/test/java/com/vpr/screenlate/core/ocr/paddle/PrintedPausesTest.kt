package com.vpr.screenlate.core.ocr.paddle

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.geometry.Box
import org.junit.Test

class PrintedPausesTest {
    private val dictionary = PaddlePipeline.dictionary(
        "大伯不能就这样完了每个字都分开走来吧他买，!到地方你会知道今晚的事许传出去对内互干涉顾总底要我做什么给律师和一笔安置她以为结束女儿起读"
            .map { it.toString() } + listOf("O", "K", "3"),
    )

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

    /** [text] with the steps to each next character in [advances], and [space] after [pause] alone. */
    private fun measured(text: String, advances: String, pause: Char, space: Float) = read(
        *text.mapIndexed { i, c -> Triple(c.toString(), advances.getOrElse(i) { '4' }.digitToInt(), if (c == pause) space else 0f) }
            .toTypedArray(),
    )

    @Test
    fun `the spaces of a compressed video are there`() {
        // As PP-OCRv6 gave them for bold subtitles with an outline on H.264 pictures, the spaces 0.23 to 0.29 wide.
        assertThat(measured("到了地方你会知道", "4546454", '方', 0.03f)).isEqualTo("到了地方 你会知道")
        assertThat(measured("今晚的事不许传出去", "44565454", '事', 0.1f)).isEqualTo("今晚的事 不许传出去")
        assertThat(measured("顾总你到底要我做什么", "464454454", '总', 0.03f)).isEqualTo("顾总 你到底要我做什么")
        assertThat(measured("我给你律师和一笔安置", "455464554", '师', 0.04f)).isEqualTo("我给你律师 和一笔安置")
        assertThat(measured("她以为这就结束了", "4464444", '为', 0.1f)).isEqualTo("她以为 这就结束了")
        // Its width alone tells this one, and one not as wide is lost: gaps without a space have as much.
        assertThat(measured("对内互不干涉", "46445", '内', 0.008f)).isEqualTo("对内 互不干涉")
        assertThat(measured("对内互不干涉", "45444", '内', 0.008f)).isEqualTo("对内互不干涉")
    }

    @Test
    fun `a gap without a space that the recognizer doubts stays closed`() {
        // The highest probabilities it gave such gaps in the same pictures, in a row and in a column.
        assertThat(measured("买来就和女儿一起读", "44444544", '儿', 0.013f)).isEqualTo("买来就和女儿一起读")
        assertThat(measured("不知道这样做我和你", "33434344", '样', 0.019f)).isEqualTo("不知道这样做我和你")
        // Half a step more than usual is no wider gap.
        assertThat(measured("这不能一个字了", "454545", '一', 0.05f)).isEqualTo("这不能一个字了")
    }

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
        assertThat(read(*line("大伯不能就这样完了", pauses = "伯", advance = 5, space = 0.01f))).isEqualTo("大伯不能就这样完了")
        // With two steps to a character, one more is no wide gap.
        assertThat(read(*line("大伯不能就这样完了", pauses = "伯样", advance = 3, usual = 2))).isEqualTo("大伯不能就这样完了")
    }

    @Test
    fun `letters set apart have no pauses`() {
        assertThat(read(*line("每个字都分开", usual = 8))).isEqualTo("每个字都分开")
        assertThat(read(*line("每个字都分开", pauses = "每个字都分", advance = 8, space = 0.2f, usual = 8))).isEqualTo("每个字都分开")
        // The recognizer half sees a space in all of them, in some more than in others.
        val apart = "每个字都分开".mapIndexed { i, c -> Triple(c.toString(), if (i == 1) 10 else 8, if (i == 1) 0.05f else 0.01f) }
        assertThat(read(*apart.toTypedArray())).isEqualTo("每个字都分开")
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
