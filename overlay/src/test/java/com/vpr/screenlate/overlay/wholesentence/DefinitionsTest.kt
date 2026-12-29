package com.vpr.screenlate.overlay.wholesentence

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.dictionary.api.model.Glossary
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test

/** The definitions are written for these tests in the markup of CC-CEDICT's and Wiktionary's Yomitan dictionaries. */
class DefinitionsTest {
    @Test
    fun `the first meaning comes without the headword and the mark`() {
        val found = definitions(cedict("""["to add feet to the snake ", ${mark("(idiom)")}, "; fig. to spoil sth by doing too much"]""", """["to overdo it"]"""))
        assertThat(found.first).isEqualTo("to add feet to the snake; fig. to spoil sth by doing too much")
        assertThat(found.label).isEqualTo(ExpressionLabel.IDIOM)
    }

    @Test
    fun `a literal meaning is followed by the real one`() {
        val found = definitions(cedict("""["lit. to speak of the wolf"]""", """["fig. the person spoken of appears"]""", """["to be early"]"""))
        assertThat(found.first).isEqualTo("lit. to speak of the wolf; fig. the person spoken of appears")
        assertThat(found.label).isNull()
    }

    @Test
    fun `marks are read as the dictionary writes them`() {
        fun label(text: String) = definitions(cedict("[\"$text\"]")).label
        assertThat(label("to share a boat (idiom, from Mencius)")).isEqualTo(ExpressionLabel.IDIOM)
        assertThat(label("to share a boat (modern idiom)")).isEqualTo(ExpressionLabel.IDIOM)
        assertThat(label("one swallow makes no spring (proverb)")).isEqualTo(ExpressionLabel.PROVERB)
        assertThat(label("no pain, no gain (saying)")).isEqualTo(ExpressionLabel.SAYING)
        // Mentions of an idiom, and words about language.
        assertThat(label("to skim (as the dragonfly in the idiom about water)")).isNull()
        assertThat(label("idiom; set phrase")).isNull()
        assertThat(label("so-so (coll.)")).isNull()
    }

    @Test
    fun `tags mark a proverb, a phrase is not enough`() {
        fun label(tags: String) = Definitions(listOf(Glossary("Wiktionary", """["never mind"]""", tags))).label
        assertThat(label("prov")).isEqualTo(ExpressionLabel.PROVERB)
        assertThat(label("n idiomatic")).isEqualTo(ExpressionLabel.IDIOM)
        assertThat(label("phrase")).isNull()
        assertThat(label("fig")).isNull()
        assertThat(label("")).isNull()
    }

    @Test
    fun `notes about the word are left out where it has a meaning`() {
        val found = definitions(cedict("""["surname Li"]""", """["CL:個|个[ge4]"]""", """["(bound form) inside"]""", """["in; within"]"""))
        assertThat(found.first).isEqualTo("(bound form) inside")
        assertThat(found.own).isEqualTo(1)
        assertThat(definitions(cedict("""["surname Li"]""")).first).isEqualTo("surname Li")
    }

    @Test
    fun `a word that only points to another gives its spellings`() {
        val link = """{"tag": "a", "href": "?query=x", "content": [{"tag": "ruby", "content": ["合得來", {"tag": "rt", "content": "héde"}]}]}"""
        val found = definitions(cedict("""["variant of ", $link, "｜", {"tag": "a", "content": "合得来"}]"""))
        assertThat(found.first).isEqualTo("variant of 合得來｜合得来")
        assertThat(found.reference).containsExactly("合得來", "合得来").inOrder()
        assertThat(definitions(cedict("""["to get along"]""", """["see 合得来"]""")).reference).isEmpty()
    }

    @Test
    fun `other dictionaries need no markup`() {
        fun first(vararg items: String) = definitions(JsonArray(items.map(::JsonPrimitive)).toString()).first
        assertThat(first("mangiare\nconsumare", "assorbire")).isEqualTo("mangiare")
        assertThat(first("")).isEmpty()
        assertThat(definitions("not json").first).isEqualTo("not json")
        val wiktionary = """[{"type":"structured-content","content":[{"tag":"details","content":[{"tag":"summary","content":"Etymology"},"old"]},""" +
            """{"tag":"ol","data":{"content":"glosses"},"content":[{"tag":"li","content":[{"tag":"div","data":{"content":"tags"},"content":"verb"},""" +
            """{"tag":"div","content":"to eat"},{"tag":"div","data":{"content":"extra-info"},"content":"example"}]}]},""" +
            """{"tag":"div","data":{"content":"backlink"},"content":"Wiktionary"}]}]"""
        assertThat(definitions(wiktionary).first).isEqualTo("to eat")
    }

    @Test
    fun `an English definition tells a verb`() {
        assertThat(definitions(cedict("""["(coll.) to go"]""")).isVerb).isTrue()
        assertThat(definitions(cedict("""["today"]""")).isVerb).isFalse()
    }

    private fun definitions(content: String) = Definitions(listOf(Glossary("CC-CEDICT", content)))
}

internal fun mark(text: String) = """{"tag":"span","content":"$text","data":{"cccedict":"usage-label"},"style":{"fontWeight":"bold"}}"""

/** [senses] are the JSON contents of the list's items. */
internal fun cedict(vararg senses: String): String =
    """[{"type":"structured-content","content":[{"tag":"div","lang":"en","content":[{"tag":"div","data":{"cccedict":"headword"},""" +
        """"content":["【",[{"tag":"span","content":"词","data":{"cccedict":"headword-simp"}}],"】"]},{"tag":"ul","data":{"cccedict":"definition"},""" +
        """"content":[${senses.joinToString(",") { """{"tag":"li","content":$it}""" }}]}]}]}]"""
