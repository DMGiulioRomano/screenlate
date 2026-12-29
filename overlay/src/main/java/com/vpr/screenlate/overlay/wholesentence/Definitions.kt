package com.vpr.screenlate.overlay.wholesentence

import com.vpr.screenlate.dictionary.api.model.Glossary
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What a dictionary calls an expression whose meaning is not that of its words. */
@Serializable
internal enum class ExpressionLabel {
    @SerialName("idiom")
    IDIOM,

    @SerialName("proverb")
    PROVERB,

    @SerialName("saying")
    SAYING,
}

/** The definitions one dictionary gives for a word, as lines of text. */
internal class Definitions(private val glossaries: List<Glossary>) {
    private val lines: List<String> by lazy(LazyThreadSafetyMode.NONE) { glossaries.flatMap { GlossaryLines.of(it.content) } }

    /** The meanings, without those that only point to another word, name a family or a measure word. */
    private val meanings: List<String> by lazy(LazyThreadSafetyMode.NONE) { lines.filterNot { SIDE_NOTE.containsMatchIn(it) } }

    /** The meanings a word has on its own, not only inside others. */
    val own: Int get() = meanings.count { !it.startsWith(BOUND_FORM) }

    /** An English definition starts a verb with "to". */
    val isVerb: Boolean get() = meanings.firstOrNull()?.replace(NOTE_BEFORE, "")?.startsWith("to ") == true

    /**
     * What the dictionary marks the word as: "(idiom)", "(proverb)" or "(saying)" in a definition, as CC-CEDICT
     * writes them, or a tag. Null when it says nothing of the sort.
     */
    val label: ExpressionLabel? by lazy(LazyThreadSafetyMode.NONE) {
        val written = lines.firstNotNullOfOrNull { LABEL.find(it) }?.groupValues?.get(1)
        written?.let(LABELS::get) ?: glossaries.asSequence()
            .flatMap { "${it.definitionTags} ${it.termTags}".split(' ') }
            .firstNotNullOfOrNull { LABELS[it.lowercase()] }
    }

    /**
     * The first meaning, or what the dictionary says instead ("see …"); empty when it says nothing. An expression's
     * literal meaning is followed by the real one where that is a line of its own.
     */
    val first: String by lazy(LazyThreadSafetyMode.NONE) {
        val index = lines.indexOf(meanings.firstOrNull() ?: lines.firstOrNull())
        val line = lines.getOrNull(index).orEmpty()
        val next = lines.getOrNull(index + 1)?.takeIf { line.startsWith("lit. ") && "fig. " !in line && it.startsWith("fig. ") }
        listOfNotNull(line, next).joinToString("; ").replace(LABEL, "").tidied()
    }

    /** The word the dictionary points to when it says nothing else, in its spellings; empty otherwise. */
    val reference: List<String> by lazy(LazyThreadSafetyMode.NONE) {
        if (meanings.isNotEmpty()) return@lazy emptyList()
        val found = lines.firstNotNullOfOrNull { REFERENCE.find(it) } ?: return@lazy emptyList()
        found.groupValues.drop(1).filter { it.isNotEmpty() }
    }

    private fun String.tidied(): String = replace(SPACES, " ").replace(" ;", ";").replace(" ,", ",").trim(' ', ';', ',').take(MAX_LENGTH)

    private companion object {
        const val MAX_LENGTH = 300
        const val BOUND_FORM = "(bound form)"
        val SPACES = Regex("\\s+")
        val NOTE_BEFORE = Regex("^(?:\\([^)]*\\) ?)+")

        /** The mark, with what may stand before it ("modern idiom") or after it ("idiom, from Mencius"). */
        val LABEL = Regex("\\((?:(?!the |cf )[A-Za-z]{3,} )?(idiom|proverb|saying)(?:[, ][^()]*)?\\)")

        /** Also as tags of Wiktionary's dictionaries. */
        val LABELS = mapOf(
            "idiom" to ExpressionLabel.IDIOM,
            "idiomatic" to ExpressionLabel.IDIOM,
            "proverb" to ExpressionLabel.PROVERB,
            "prov" to ExpressionLabel.PROVERB,
            "saying" to ExpressionLabel.SAYING,
        )
        val SIDE_NOTE = Regex(
            "^(?:\\([^)]*\\) ?)*(?:surname |(?:[A-Za-z]+ )?variant of |used in |see |see also |also written |also pr\\. |" +
                "abbr\\. for |CL:|same as |old name |name of |Taiwan pr\\. |equivalent )",
        )
        const val HAN = "[\\p{script=Han}，·]+"
        val REFERENCE = Regex("(?:^|\\s)(?:see|see also|variant of|same as) ($HAN)(?:[｜|]($HAN))?")
    }
}

/** The text of a definition as a dictionary shows it, a line for each of its lines. */
internal object GlossaryLines {
    /** [content] is a Yomitan glossary: a list of texts, structured content and images, as JSON. */
    fun of(content: String): List<String> {
        val parsed = try {
            Json.parseToJsonElement(content)
        } catch (_: SerializationException) {
            JsonPrimitive(content)
        }
        val text = StringBuilder()
        if (parsed is JsonArray) parsed.forEach { text.block { write(it) } } else text.write(parsed)
        return text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun StringBuilder.write(node: JsonElement) {
        when (node) {
            is JsonPrimitive -> append(node.contentOrNull.orEmpty())
            is JsonArray -> node.forEach { write(it) }
            is JsonObject -> writeTag(node)
        }
    }

    private fun StringBuilder.writeTag(node: JsonObject) {
        val tag = node.text("tag")
        when {
            node.text("type") == "text" -> append(node.text("text").orEmpty())
            tag == "br" -> append('\n')
            tag in SKIPPED_TAGS || node.text("type") == "image" || node.isBesideMeaning() -> Unit
            tag in BLOCK_TAGS -> block { node["content"]?.let { write(it) } }
            else -> node["content"]?.let { write(it) }
        }
    }

    private inline fun StringBuilder.block(content: StringBuilder.() -> Unit) {
        append('\n')
        content()
        append('\n')
    }

    /** Headwords, examples and the like, by the names dictionaries give their parts. */
    private fun JsonObject.isBesideMeaning(): Boolean =
        (this["data"] as? JsonObject)?.values.orEmpty().any { BESIDE_MEANING.containsMatchIn((it as? JsonPrimitive)?.contentOrNull.orEmpty()) }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private val BLOCK_TAGS = setOf("div", "p", "ul", "ol", "li", "table", "tr", "blockquote")
    private val SKIPPED_TAGS = setOf("rt", "rp", "img", "details", "summary")
    private val BESIDE_MEANING = Regex(
        "(?:^|[-_ ])(?:headword|examples?|extra-info|backlink|attribution|preamble|tags?|part-of-speech|forms|xref)(?:$|[-_ ])",
        RegexOption.IGNORE_CASE,
    )
}
