package com.vpr.screenlate.overlay.wholesentence

import com.vpr.screenlate.core.common.language.LanguageSupport
import com.vpr.screenlate.dictionary.api.model.LookupResult
import java.text.Normalizer

/** The marks of the four tones, apart from their letter. */
internal const val TONE_MARKS = "\u0304\u0301\u030C\u0300"

/** One reading of a word, with what the word's first dictionary says about it. */
internal class WordReading(val result: LookupResult, val definitions: Definitions) {
    val reading: String get() = result.term.reading
}

/** The word before or after another in the same clause; [next] is the one after it. Both are asked only where it matters. */
internal class NextWord(val text: String, next: () -> NextWord? = { null }, isVerb: () -> Boolean) {
    val isVerb: Boolean by lazy(LazyThreadSafetyMode.NONE, isVerb)
    val next: NextWord? by lazy(LazyThreadSafetyMode.NONE, next)
}

/**
 * The reading of a word that has several (得 is dé, de and děi). A word of more characters settles the reading of each
 * of them; these rules are for the word itself: the grammar around it, then the usual reading, then the reading the
 * dictionary says most about.
 */
internal class WordReadings(private val support: LanguageSupport) {
    /** One of [readings], which are not empty; [before] and [after] are null at the edge of a clause. */
    fun choose(text: String, readings: List<WordReading>, before: NextWord?, after: NextWord?): WordReading {
        val first = readings.first()
        if (readings.all { it.reading == first.reading }) return first
        // A capital letter starts the reading of a name.
        val common = readings.filterNot { it.reading.firstOrNull()?.isUpperCase() == true }.ifEmpty { readings }
        val wanted = byGrammar(text, before, after) ?: USUAL[text]
        wanted?.let { reading -> (common + readings).firstOrNull { same(it.reading, reading) } }?.let { return it }
        val best = common.maxBy { it.definitions.own }
        // 东西 is dōngxi, not dōngxī: speech drops the tone of the last syllable where the dictionary has both.
        return common.filter { it.definitions.own >= best.definitions.own && isLighter(it.reading, best.reading) }
            .minBy { it.reading.decomposed().length }
    }

    private fun byGrammar(text: String, before: NextWord?, after: NextWord?): String? = when (text) {
        "得" -> when {
            before != null && before.text.last() !in BEFORE_MUST -> "de"
            after != null && startsAction(after) -> "děi"
            else -> "dé"
        }
        "地" -> if (before != null && after?.isVerb == true) "de" else "dì"
        "过", "過" -> if (before?.isVerb == true) "guo" else "guò"
        "了" -> if (before != null && (before.text.last() == '不' || before.text.length > 1 && before.text.last() == '得')) "liǎo" else "le"
        "只" -> if (before != null && before.text.last() in BEFORE_COUNTED) "zhī" else "zhǐ"
        "长", "長" -> if (after != null && after.text.first() in "出得成") "zhǎng" else null
        // 还了 is "paid back", but 还了解 "also understands".
        "还", "還" -> if (after != null && (after.text == "了" || after.text.first() in "钱錢书書债債给給")) "huán" else "hái"
        else -> if (before != null) PARTICLES[text] else null
    }

    /** Whether what has to be done begins with [word]: a verb, or an adverb or a preposition before it (得好好想想). */
    private fun startsAction(word: NextWord): Boolean = when {
        word.text.first() in AFTER_VERB -> false
        word.isVerb || word.text in ACTION -> true
        else -> word.text in MAYBE_ACTION && word.next?.let(::startsAction) == true
    }

    private fun same(a: String, b: String) = support.normalizeReading(a) == support.normalizeReading(b)

    /** Whether [reading] is [full], or that without the tones of some syllables. */
    private fun isLighter(reading: String, full: String): Boolean {
        val light = reading.decomposed()
        var index = 0
        for (c in full.decomposed()) {
            if (light.getOrNull(index) == c) index++ else if (c !in TONE_MARKS) return false
        }
        return index == light.length
    }

    private fun String.decomposed(): String = Normalizer.normalize(this, Normalizer.Form.NFD)

    private companion object {
        /** 得 after these is a verb of its own (我得走了): persons and adverbs. */
        const val BEFORE_MUST = "我你妳您他她它咱们們谁誰人还還就也都又总總只可非必"

        /** What follows a verb, so 得 before it is one (我得了奖). */
        const val AFTER_VERB = "了到过過"

        /**
         * What only an action begins with, not a thing to get (得 as dé): adverbs, prepositions, and verbs that the
         * dictionary explains as nouns first (休息 "rest").
         */
        val ACTION = setOf(
            "好好", "好好儿", "好好兒", "先", "再", "马上", "馬上", "赶紧", "趕緊", "赶快", "趕快", "赶忙", "趕忙", "立刻", "立即",
            "尽快", "盡快", "尽量", "盡量", "亲自", "親自", "不停", "不断", "不斷", "把", "跟", "给", "給", "在", "对", "對", "从", "從", "向",
            "为", "為", "替", "按", "休息", "慢慢来", "慢慢來",
        )

        /** What can stand alone after 得 or be a thing as well (早点 "breakfast"): the word after it tells. */
        val MAYBE_ACTION = setOf(
            "早", "早点", "早點", "早些", "晚", "晚点", "晚點", "多", "多多", "少", "快", "快点", "快點", "慢", "慢点", "慢點", "慢慢",
            "一起", "自己", "重新", "认真", "認真", "仔细", "仔細", "也", "都", "就", "一直", "经常", "經常", "常", "常常", "每天", "今天",
            "明天", "现在", "現在",
        )
        const val BEFORE_COUNTED = "一二三四五六七八九十百千两兩几幾这這那哪每半多0123456789"

        /** Characters that lose their tone after a word. */
        val PARTICLES = mapOf(
            "的" to "de", "着" to "zhe", "著" to "zhe", "吗" to "ma", "嗎" to "ma", "吧" to "ba", "呢" to "ne", "啊" to "a",
            "啦" to "la", "嘛" to "ma", "呀" to "ya", "哦" to "o", "喔" to "o", "哇" to "wa", "耶" to "ye", "哟" to "yo",
            "喲" to "yo", "咯" to "lo", "呗" to "bei", "唄" to "bei", "啰" to "luo", "囉" to "luo", "喽" to "lou", "嘍" to "lou",
        )

        /**
         * The usual reading of words the dictionaries say more about in another one (没 mò "to sink", 教授 jiāoshòu "to
         * teach").
         */
        val USUAL = mapOf(
            "的" to "de", "着" to "zhe", "著" to "zhe", "啊" to "ā", "吗" to "ma", "嗎" to "ma", "长" to "cháng", "長" to "cháng",
            "为" to "wèi", "為" to "wèi", "没" to "méi", "沒" to "méi", "重" to "zhòng", "教" to "jiāo", "相" to "xiāng",
            "空" to "kōng", "倒" to "dào", "数" to "shù", "數" to "shù", "处" to "chù", "處" to "chù", "尽" to "jǐn",
            "几" to "jǐ", "幾" to "jǐ", "雨" to "yǔ", "喝" to "hē", "藏" to "cáng", "转" to "zhuǎn", "轉" to "zhuǎn",
            "卡" to "kǎ", "供" to "gōng", "儿" to "ér", "兒" to "ér", "圣" to "shèng", "聖" to "shèng", "吓" to "xià", "嚇" to "xià",
            "术" to "shù", "術" to "shù", "夫" to "fū", "么" to "me", "麼" to "me", "率" to "lǜ",
            "衣" to "yī", "妻" to "qī", "担" to "dān", "擔" to "dān", "挑" to "tiāo", "涨" to "zhǎng", "漲" to "zhǎng", "炮" to "pào",
            "喷" to "pēn", "噴" to "pēn", "趟" to "tàng", "扛" to "káng", "咳" to "ké", "唉" to "āi", "哄" to "hǒng", "溜" to "liū",
            "淋" to "lín", "衰" to "shuāi", "哑" to "yǎ", "啞" to "yǎ", "菌" to "jūn", "症" to "zhèng", "校" to "xiào",
            "冯" to "féng", "馮" to "féng", "贾" to "jiǎ", "賈" to "jiǎ", "陆" to "lù", "陸" to "lù",
            "教授" to "jiàoshòu", "教学" to "jiàoxué", "教學" to "jiàoxué",
            "女人" to "nǚrén", "人家" to "rénjia", "老公" to "lǎogōng", "看好" to "kànhǎo",
            "地方" to "dìfang", "生意" to "shēngyi", "大夫" to "dàifu",
        )
    }
}
