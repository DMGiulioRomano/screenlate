package com.vpr.screenlate.overlay.translate

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class TranslatorSettingsTest {

    private val store = MemoryDataStore()

    private fun settings(phoneLanguage: String?) = TranslatorSettings(store) { phoneLanguage }

    @Test
    fun `at first it is on, into Italian on a phone in Italian and into English on any other`() = runTest {
        assertThat(settings("it").choice.first()).isEqualTo(TranslatorChoice(true, TranslationTarget.ITALIAN))
        for (language in listOf("en", "de", "zh", null)) {
            assertThat(settings(language).choice.first()).isEqualTo(TranslatorChoice(true, TranslationTarget.ENGLISH))
        }
        assertThat(store.data.first().asMap()).isEmpty()
    }

    @Test
    fun `a choice stays when the phone's language changes`() = runTest {
        settings("it").setTarget(TranslationTarget.ITALIAN)
        settings("it").setEnabled(false)
        assertThat(settings("en").choice.first()).isEqualTo(TranslatorChoice(false, TranslationTarget.ITALIAN))
        assertThat(store.data.first().asMap().keys.map { it.name })
            .containsExactly("translator_enabled", "translator_target")
    }

    @Test
    fun `a language this version does not know counts as no choice`() = runTest {
        store.edit { it[stringPreferencesKey("translator_target")] = "xx" }
        assertThat(settings("it").choice.first().target).isEqualTo(TranslationTarget.ITALIAN)
    }
}
