package com.vpr.screenlate.overlay.translate

/**
 * Plain text to and from the HTML that Offline Translator reads and answers with. Only text goes through here, never
 * markup.
 */
internal object HtmlText {
    /** [text] as HTML that shows exactly it. */
    fun encode(text: String): String = buildString(text.length) {
        for (char in text) {
            when (char) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(char)
            }
        }
    }

    /**
     * The text [html] shows. Every reference is read once, so `&amp;lt;` is the text `&lt;`; what is no reference this
     * knows stays as it is.
     */
    fun decode(html: String): String = REFERENCE.replace(html) { match ->
        val name = match.groupValues[1]
        val text = when {
            name.startsWith("#x", ignoreCase = true) -> character(name.drop(2), radix = 16)
            name.startsWith("#") -> character(name.drop(1), radix = 10)
            else -> NAMED[name]
        }
        text ?: match.value
    }

    private fun character(digits: String, radix: Int): String? {
        val codePoint = digits.toIntOrNull(radix) ?: return null
        val shown = Character.isValidCodePoint(codePoint) && codePoint !in SURROGATES && codePoint != 0
        return if (shown) String(Character.toChars(codePoint)) else null
    }

    private val REFERENCE = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,6});")
    private val SURROGATES = 0xD800..0xDFFF

    /** The names an HTML serializer writes text with. A no-break space becomes a plain one: the text is only read. */
    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ")
}
