package com.vpr.screenlate.dictionary.api.imports

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import org.junit.Test

class ShippedVersionTest {
    private fun installed(revision: String, priority: Int = 0) = DictionaryEntity(
        title = "CC-CEDICT [$revision]", revision = revision, kind = DictionaryKind.TERM, sourceLanguage = "zh", targetLanguage = "en",
        frequencyMode = null, enabled = true, priority = priority, directory = "d", termCount = 1, frequencyCount = 0,
        pitchCount = 0, kanjiCount = 0, mediaCount = 0, isUpdatable = true, indexUrl = "https://example.org/index.json",
        downloadUrl = null, author = null, url = null, description = null, attribution = null, bundled = false, importedAt = 0,
    )

    private val shipped = BundledDictionaries.Copy("CC-CEDICT [2026-12-27]", "2026-12-27")

    @Test
    fun `an older copy may switch to the carried version, also one that could update itself`() {
        val old = installed("2026-12-26")
        assertThat(olderThanShipped(listOf(old), shipped)).isEqualTo(old)
        assertThat(olderThanShipped(listOf(installed("2026-10-01", priority = 4), installed("2026-12-26", priority = 2)), shipped)?.revision)
            .isEqualTo("2026-12-26")
    }

    @Test
    fun `the same version, a newer one and one next to an old copy stay`() {
        assertThat(olderThanShipped(listOf(installed("2026-12-27")), shipped)).isNull()
        assertThat(olderThanShipped(listOf(installed("2027-01-03")), shipped)).isNull()
        assertThat(olderThanShipped(listOf(installed("2026-12-26"), installed("2026-12-27")), shipped)).isNull()
    }

    @Test
    fun `nothing is offered for revisions that cannot be compared, or without a copy or a carried version`() {
        assertThat(olderThanShipped(listOf(installed("my own edit")), shipped)).isNull()
        assertThat(olderThanShipped(listOf(installed("2026-12-26")), shipped.copy(revision = ""))).isNull()
        assertThat(olderThanShipped(listOf(installed("2026-12-26")), null)).isNull()
        assertThat(olderThanShipped(emptyList(), shipped)).isNull()
    }
}
