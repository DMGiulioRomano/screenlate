package com.vpr.screenlate.dictionary.api.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What a Chinese character is made of. Data the source lacks is null, empty or false, never guessed.
 *
 * @property character the character itself with its reading and meaning.
 * @property radical may be [character] itself.
 * @property parts the characters it is written with, in writing order, without repeats ([ComposedCharacter.count]).
 * @property partsMissing it has more parts than [parts], which are no characters of their own.
 * @property meaning the character that gives the meaning. It is not always one of [parts]: a simplified character
 *   can keep the explanation of its traditional form.
 * @property sound the character that gives the sound; as [meaning], not always one of [parts].
 * @property hint English explanation; for [CompositionType.MEANING_AND_SOUND] the meaning that [meaning] gives.
 */
@Serializable
data class CharacterComposition(
    val character: ComposedCharacter,
    val radical: ComposedCharacter? = null,
    val parts: List<ComposedCharacter> = emptyList(),
    val partsMissing: Boolean = false,
    val type: CompositionType? = null,
    val meaning: ComposedCharacter? = null,
    val sound: ComposedCharacter? = null,
    val hint: String = "",
)

/**
 * @property pinyin its readings, separated by spaces.
 * @property definition in English.
 * @property count how many times a part is written.
 */
@Serializable
data class ComposedCharacter(
    val character: String,
    val pinyin: String = "",
    val definition: String = "",
    val count: Int = 1,
)

@Serializable
enum class CompositionType {
    /** A drawing of the thing. */
    @SerialName("pictographic")
    PICTOGRAPHIC,

    /** Parts, or a sign, that suggest an idea. */
    @SerialName("ideographic")
    IDEOGRAPHIC,

    /** One part for the meaning and one for the sound. */
    @SerialName("meaning_sound")
    MEANING_AND_SOUND,
}
