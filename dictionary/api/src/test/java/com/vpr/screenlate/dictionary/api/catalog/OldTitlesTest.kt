package com.vpr.screenlate.dictionary.api.catalog

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import org.junit.Test

class OldTitlesTest {
    private val jmdict = CatalogEntry(
        id = "jmdict", title = "jmdict", installedTitle = "JMdict [", oldTitles = listOf("JMdict"), kind = DictionaryKind.TERM,
        sourceLanguage = "ja", indexUrl = "https://example.org/jmdict.json", downloadUrl = "https://example.org/jmdict.zip",
    )

    @Test
    fun `old titles match whole or dated, never as a prefix of another dictionary`() {
        assertThat(jmdict.matches(null, "JMdict")).isTrue()
        assertThat(jmdict.matches(null, "JMdict [2024-01-01]")).isTrue()
        assertThat(jmdict.matches(null, "JMdict (Russian)")).isFalse()
        assertThat(jmdict.matches(null, "JMdictExtra")).isFalse()
    }
}
