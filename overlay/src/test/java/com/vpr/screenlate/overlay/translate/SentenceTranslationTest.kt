package com.vpr.screenlate.overlay.translate

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.overlay.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test

class SentenceTranslationTest {

    private class FakeTranslation(
        private val available: Boolean = true,
        private val answer: () -> TranslationResult = { TranslationResult.Success("The cat sleeps.", R.string.overlay_translation_source) },
    ) : SentenceTranslation {
        var asked = 0
        override fun available(language: Language) = flowOf(available)
        override suspend fun translate(sentence: String, language: Language): TranslationResult {
            asked++
            return answer()
        }
    }

    private suspend fun SentenceTranslation.note(session: PopupTranslationSession = PopupTranslationSession()) =
        forNote(SENTENCE, Language.CHINESE, session)

    @Test
    fun `without a translator the button is hidden and a note gets no translation`() = runBlocking {
        val none = NoSentenceTranslation()

        assertThat(none.available(Language.CHINESE).first()).isFalse()
        assertThat(none.translate(SENTENCE, Language.CHINESE)).isEqualTo(TranslationResult.Failure())
        assertThat(none.note()).isNull()
    }

    @Test
    fun `an unavailable translator is not asked for a note`() = runBlocking {
        val translation = FakeTranslation(available = false)

        assertThat(translation.note()).isNull()
        assertThat(translation.asked).isEqualTo(0)
    }

    @Test
    fun `a note reuses the translation the popup showed`() = runBlocking {
        val translation = FakeTranslation()
        val session = PopupTranslationSession().apply { setTranslation(SENTENCE, "Shown.") }

        assertThat(translation.note(session)).isEqualTo("Shown.")
        assertThat(translation.asked).isEqualTo(0)
        assertThat(translation.note()).isEqualTo("The cat sleeps.")
    }

    @Test
    fun `a translator that fails leaves the field of a note empty`() = runBlocking {
        assertThat(FakeTranslation { TranslationResult.Failure(R.string.translation_failed_other) }.note()).isNull()
        assertThat(FakeTranslation { error("broken") }.note()).isNull()
    }

    @Test
    fun `a cancelled translation stays cancelled`() = runBlocking {
        val outcome = runCatching { FakeTranslation { throw CancellationException("closed") }.note() }

        assertThat(outcome.exceptionOrNull()).isInstanceOf(CancellationException::class.java)
    }

    private companion object {
        const val SENTENCE = "猫在睡觉。"
    }
}
