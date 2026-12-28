package com.vpr.screenlate.dictionary.api.characters

import android.content.Context
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.dictionary.api.model.CharacterComposition
import com.vpr.screenlate.dictionary.api.model.ComposedCharacter
import com.vpr.screenlate.dictionary.api.model.CompositionType
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What Chinese characters are made of, from the table that fork/character_compositions.py writes during the build. It
 * is read again for each character, which takes less time than a tap: phones with little memory keep nothing of it.
 */
class CharacterCompositions internal constructor(private val read: () -> ByteArray) {
    @Inject
    constructor(@ApplicationContext context: Context) : this({ context.assets.open(ASSET).use { it.readBytes() } })

    /** The composition of [character], simplified or traditional; null when the table does not have it. */
    suspend fun of(character: String): CharacterComposition? = withContext(Dispatchers.IO) {
        try {
            CompositionTable(read()).composition(character)
        } catch (e: IOException) {
            Log.w(TAG, "Compositions cannot be read", e.redacted())
            null
        }
    }

    private companion object {
        const val TAG = "CharacterCompositions"
        const val ASSET = "characters/compositions.tsv"
    }
}

/** [bytes] are UTF-8 lines sorted by their bytes; the first field of each is the character. */
private class CompositionTable(private val bytes: ByteArray) {
    fun composition(character: String): CharacterComposition? {
        val fields = fields(character) ?: return null
        val parts = fields[PARTS].characters()
        return CharacterComposition(
            character = described(character),
            radical = fields[RADICAL].describedOrNull(),
            parts = parts.filter { it != UNKNOWN }.groupingBy { it }.eachCount()
                .map { (part, count) -> described(part).copy(count = count) },
            partsMissing = UNKNOWN in parts,
            type = TYPES[fields[TYPE]],
            meaning = fields[SEMANTIC].describedOrNull(),
            sound = fields[PHONETIC].describedOrNull(),
            hint = fields[HINT],
        )
    }

    private fun String.describedOrNull(): ComposedCharacter? = takeIf { it.isNotEmpty() }?.let(::described)

    private fun described(character: String): ComposedCharacter {
        val fields = fields(character)
        return ComposedCharacter(character, fields?.get(PINYIN).orEmpty(), fields?.get(DEFINITION).orEmpty())
    }

    /** The fields of the line of [character], found by halving the table. */
    private fun fields(character: String): List<String>? {
        val key = character.encodeToByteArray()
        var low = 0
        var high = bytes.size
        while (low < high) {
            var start = (low + high) / 2
            while (start > low && bytes[start - 1] != LINE_END) start--
            var end = start
            while (end < high && bytes[end] != LINE_END) end++
            val order = compare(key, start, end)
            when {
                order == 0 -> return bytes.decodeToString(start, end).split('\t').takeIf { it.size == FIELDS }
                order < 0 -> high = start
                else -> low = end + 1
            }
        }
        return null
    }

    /** Compares [key] with the first field of the line between [start] and [end], as unsigned bytes. */
    private fun compare(key: ByteArray, start: Int, end: Int): Int {
        for (index in key.indices) {
            val at = start + index
            if (at >= end || bytes[at] == FIELD_END) return 1
            val order = key[index].toUByte().compareTo(bytes[at].toUByte())
            if (order != 0) return order
        }
        val next = start + key.size
        return if (next >= end || bytes[next] == FIELD_END) 0 else -1
    }

    private fun String.characters(): List<String> = buildList {
        var index = 0
        while (index < length) {
            val end = offsetByCodePoints(index, 1)
            add(substring(index, end))
            index = end
        }
    }

    // The fields of character_compositions.py; the character itself is the first one.
    private companion object {
        const val PINYIN = 1
        const val DEFINITION = 2
        const val RADICAL = 3
        const val PARTS = 4
        const val TYPE = 5
        const val SEMANTIC = 6
        const val PHONETIC = 7
        const val HINT = 8
        const val FIELDS = 9
        const val UNKNOWN = "？"
        const val LINE_END = '\n'.code.toByte()
        const val FIELD_END = '\t'.code.toByte()
        val TYPES = mapOf(
            "p" to CompositionType.PICTOGRAPHIC,
            "i" to CompositionType.IDEOGRAPHIC,
            "s" to CompositionType.MEANING_AND_SOUND,
        )
    }
}
