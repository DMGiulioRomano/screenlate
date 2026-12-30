package com.vpr.screenlate.core.common.language

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BilingualLinesTest {
    private fun parts(vararg lines: String): List<String> {
        val starts = ChineseSupport.paragraphStarts(lines.toList())
        return (listOf(0) + starts + lines.size).zipWithNext { from, to -> lines.toList().subList(from, to).joinToString("|") }
    }

    @Test
    fun `a translation above, below or between is another text`() {
        assertThat(parts("她以为这就结束了", "She thinks this is over.")).containsExactly("她以为这就结束了", "She thinks this is over.").inOrder()
        assertThat(parts("She thinks this is over.", "她以为这就结束了")).containsExactly("She thinks this is over.", "她以为这就结束了").inOrder()
        assertThat(parts("你先走", "我等他", "You go first", "I'll wait for him"))
            .containsExactly("你先走|我等他", "You go first|I'll wait for him").inOrder()
        assertThat(parts("你好吗", "How are you", "我很好", "I'm fine")).hasSize(4)
        assertThat(parts("你在干什么", "WHAT ARE YOU DOING", "放开我")).hasSize(3)
        assertThat(parts("你好吗", "Как дела", "我很好")).hasSize(3)
    }

    @Test
    fun `one word is a translation at the edge and a name inside the sentence`() {
        assertThat(parts("谢谢", "Thanks")).hasSize(2)
        assertThat(parts("快跑", "Run!", "他来了")).hasSize(3)
        assertThat(parts("我在", "Netflix", "上看过")).hasSize(1)
        assertThat(parts("离这里只有五", "km", "左右")).hasSize(1)
    }

    @Test
    fun `names of more words stay inside the sentence, on two lines too`() {
        assertThat(parts("我昨天买了一台", "iPhone 15 Pro Max", "然后就后悔了")).hasSize(1)
        assertThat(parts("这幅画是", "Leonardo", "da Vinci", "画的")).hasSize(1)
        assertThat(parts("他最喜欢", "Lord of the Rings", "这本书")).hasSize(1)
    }

    @Test
    fun `digits and punctuation go with the line before them`() {
        assertThat(parts("他出生在", "1998", "年的冬天")).hasSize(1)
        assertThat(parts("一共是", "3000")).hasSize(1)
        assertThat(parts("1998", "年的冬天")).hasSize(1)
        assertThat(parts("怎么会这样", "……", "How could this happen", "?!")).containsExactly("怎么会这样|……", "How could this happen|?!").inOrder()
    }

    @Test
    fun `text of one script and the other languages stay as they are`() {
        assertThat(parts("我用iPhone拍照", "然后发给他")).hasSize(1)
        assertThat(parts("She thinks", "this is over.")).hasSize(1)
        assertThat(ChineseSupport.paragraphStarts(emptyList())).isEmpty()
        assertThat(JapaneseSupport.paragraphStarts(listOf("これは終わり", "This is over."))).isEmpty()
        assertThat(CantoneseSupport.paragraphStarts(listOf("佢以為完咗", "She thinks this is over."))).isEmpty()
    }
}
