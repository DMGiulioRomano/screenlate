package com.vpr.screenlate.overlay.translate

/**
 * Corrects a few words that keep Traditional characters after a conversion to Simplified ones, for the text a translation
 * is asked for. 覆 and 藉 are right as they are in other words (覆盖, 狼藉), so the table of characters leaves them.
 */
internal object SimplifiedSpelling {
    fun of(text: String): String = WORDS.fold(text) { written, (word, simplified) -> word.replace(written, simplified) }

    private val WORDS = listOf(
        // The table writes 噁 as 𫫇, right in chemistry only.
        Regex("(?:噁|𫫇)心") to "恶心",
        // Not where 覆 begins a word of its own: 雪反覆盖了路.
        Regex("(?<=[反回])覆(?![盖蓋灭滅没沒])") to "复",
        Regex("(?<![慰狼])藉口") to "借口",
        // Spellings of Hong Kong.
        Regex("衞") to "卫",
        Regex("閲") to "阅",
    )
}
