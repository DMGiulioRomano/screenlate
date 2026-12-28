package com.vpr.screenlate.dictionaries

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RenamedDictionarySettingsTest {
    private val old = "CC-CEDICT [2026-12-26]"
    private val new = "CC-CEDICT [2026-12-27]"
    private val folded = stringSetPreferencesKey("popup_collapsed_dictionaries")
    private val anki = stringPreferencesKey("anki_settings_zh")
    private val css = stringPreferencesKey("popup_custom_css_zh")

    @Test
    fun `the settings of a dictionary follow its new title`() {
        val prefs = mutablePreferencesOf(
            folded to setOf(old, "wty-zh-en"),
            anki to """{"fields":{"Meaning":"{single-glossary-cc-cedict-2026-12-26}<br>{single-glossary-cc-cedict-2026-12-26-brief}"}}""",
            css to "[data-dictionary=\"$old\"] { color: red } [data-dictionary=\"wty-zh-en\"] { color: blue }",
        )

        renameDictionary(prefs, old, new)

        assertThat(prefs[folded]).containsExactly(new, "wty-zh-en")
        assertThat(prefs[anki])
            .isEqualTo("""{"fields":{"Meaning":"{single-glossary-cc-cedict-2026-12-27}<br>{single-glossary-cc-cedict-2026-12-27-brief}"}}""")
        assertThat(prefs[css]).isEqualTo("[data-dictionary=\"$new\"] { color: red } [data-dictionary=\"wty-zh-en\"] { color: blue }")
    }

    @Test
    fun `settings that do not name the dictionary are not written`() {
        val prefs = mutablePreferencesOf(folded to setOf("wty-zh-en"), stringPreferencesKey("theme_mode") to "DARK")
        val before = prefs.toPreferences()

        renameDictionary(prefs, old, new)

        assertThat(prefs.toPreferences()).isEqualTo(before)
    }

    @Test
    fun `a marker of a dictionary whose name only starts the same stays`() {
        val text = "{single-glossary-cc-cedict} {single-glossary-cc-cedict-hanzi} {single-frequency-cc-cedict} {expression}"

        assertThat(renameMarkers(text, "CC-CEDICT", "CC-CEDICT [2026-12-27]"))
            .isEqualTo("{single-glossary-cc-cedict-2026-12-27} {single-glossary-cc-cedict-hanzi} {single-frequency-cc-cedict-2026-12-27} {expression}")
    }
}
