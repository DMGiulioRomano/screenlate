package com.vpr.screenlate.overlay.translate

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PopupTranslationSessionTest {

    private val session = PopupTranslationSession()

    @Test
    fun `stored translation is retrieved for matching sentence`() {
        session.setTranslation("今日は。", "Hello.")
        assertThat(session.getTranslation("今日は。")).isEqualTo("Hello.")
        assertThat(session.getTranslation("さようなら。")).isNull()
    }

    @Test
    fun `distinct sentences maintain distinct translations`() {
        session.setTranslation("一", "One")
        session.setTranslation("二", "Two")

        assertThat(session.getTranslation("一")).isEqualTo("One")
        assertThat(session.getTranslation("二")).isEqualTo("Two")
    }

    @Test
    fun `clear drops all translations`() {
        session.setTranslation("テスト", "Test")

        session.clear()

        assertThat(session.getTranslation("テスト")).isNull()
    }
}
