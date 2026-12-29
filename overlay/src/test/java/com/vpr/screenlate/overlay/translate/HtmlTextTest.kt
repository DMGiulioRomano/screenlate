package com.vpr.screenlate.overlay.translate

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HtmlTextTest {

    @Test
    fun `text becomes html that shows the same`() {
        assertThat(HtmlText.encode("""a < b & c > d "e" 'f'"""))
            .isEqualTo("a &lt; b &amp; c &gt; d &quot;e&quot; &#39;f&#39;")
        assertThat(HtmlText.encode("他说：“你好。”")).isEqualTo("他说：“你好。”")
        assertThat(HtmlText.encode("<script>alert(1)</script>")).isEqualTo("&lt;script&gt;alert(1)&lt;/script&gt;")
    }

    @Test
    fun `what is encoded is decoded to the same text`() {
        for (text in listOf("", "猫", "&", "&amp;", "&amp;lt;", "<b>A&B</b>", "\"'<>&", "R&D; &#39; &quot", "𠮷野家 & 😀")) {
            assertThat(HtmlText.decode(HtmlText.encode(text))).isEqualTo(text)
        }
    }

    @Test
    fun `every way to write a character is read`() {
        assertThat(HtmlText.decode("&lt;&gt;&amp;&quot;&apos;")).isEqualTo("<>&\"'")
        assertThat(HtmlText.decode("l&#39;ora &#x27;x&#X27; &#128512;")).isEqualTo("l'ora 'x' 😀")
        assertThat(HtmlText.decode("10&nbsp;euro")).isEqualTo("10 euro")
    }

    @Test
    fun `a reference is read once`() {
        assertThat(HtmlText.decode("&amp;lt;")).isEqualTo("&lt;")
        assertThat(HtmlText.decode("&amp;#39;")).isEqualTo("&#39;")
    }

    @Test
    fun `what is no reference stays`() {
        for (text in listOf("A & B", "AT&T", "&unknown;", "&;", "&#;", "&#0;", "&#xD800;", "&#9999999;", "perché?")) {
            assertThat(HtmlText.decode(text)).isEqualTo(text)
        }
    }
}
