package com.vpr.screenlate.dictionary.api.characters

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.dictionary.api.model.CharacterComposition
import com.vpr.screenlate.dictionary.api.model.ComposedCharacter
import com.vpr.screenlate.dictionary.api.model.CompositionType
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Test

class CharacterCompositionsTest {
    private val compositions = CharacterCompositions {
        listOf(
            "一\tyī\tone\t一\t\ti\t\t\tRepresents heaven",
            "丨\t\tline\t丨\t\t\t\t\t",
            "卩\tjié\tseal\t卩\t丨？\tp\t\t\tA kneeling person",
            "女\tnǚ\twoman, girl; female\t女\t\tp\t\t\tA woman turned to the side",
            "妈\tmā\tmother, mama\t女\t女马\ts\t女\t马\twoman",
            "媽\tmā\tmother, mama\t女\t女馬\ts\t女\t馬\twoman",
            "木\tmù\ttree; wood\t木\t\tp\t\t\tA tree",
            "森\tsēn\tforest\t木\t木木木\ti\t\t\tThree trees",
            "父\tfù\tfather\t父\t\ti\t\t\tA hand",
            "爷\tyé\tgrandfather\t父\t父卩\ts\t父\t耶\tfather",
            "耶\tyé\t\t耳\t\ts\t\t\t",
            "馬\tmǎ\thorse\t馬\t\tp\t\t\tA horse",
            "马\tmǎ\thorse\t马\t一？\tp\t\t\tSimplified form of 馬",
            "𠂇\t\thand\t𠂇\t\t\t\t\t",
        ).joinToString("") { it + "\n" }.toByteArray()
    }

    private val woman = ComposedCharacter("女", "nǚ", "woman, girl; female")
    private val horse = ComposedCharacter("马", "mǎ", "horse")

    @Test
    fun `a simplified character of a meaning and a sound`() = runTest {
        assertThat(compositions.of("妈")).isEqualTo(
            CharacterComposition(
                character = ComposedCharacter("妈", "mā", "mother, mama"),
                radical = woman,
                parts = listOf(woman, horse),
                type = CompositionType.MEANING_AND_SOUND,
                meaning = woman,
                sound = horse,
                hint = "woman",
            ),
        )
    }

    @Test
    fun `its traditional form`() = runTest {
        val found = compositions.of("媽")!!
        assertThat(found.parts.map { it.character }).containsExactly("女", "馬").inOrder()
        assertThat(found.sound).isEqualTo(ComposedCharacter("馬", "mǎ", "horse"))
    }

    @Test
    fun `a repeated part is there once with its count`() = runTest {
        assertThat(compositions.of("森")!!.parts).containsExactly(ComposedCharacter("木", "mù", "tree; wood", count = 3))
    }

    @Test
    fun `a sound that is not a written part`() = runTest {
        val found = compositions.of("爷")!!
        assertThat(found.parts.map { it.character }).containsExactly("父", "卩").inOrder()
        assertThat(found.sound).isEqualTo(ComposedCharacter("耶", "yé", ""))
    }

    @Test
    fun `parts the data does not know`() = runTest {
        val found = compositions.of("马")!!
        assertThat(found.parts.map { it.character }).containsExactly("一")
        assertThat(found.partsMissing).isTrue()
        assertThat(compositions.of("妈")!!.partsMissing).isFalse()
    }

    @Test
    fun `missing data stays missing`() = runTest {
        val line = ComposedCharacter("丨", "", "line")
        assertThat(compositions.of("丨")).isEqualTo(CharacterComposition(character = line, radical = line))
    }

    @Test
    fun `every character of the table is found`() = runTest {
        for (character in listOf("一", "丨", "卩", "女", "妈", "媽", "木", "森", "父", "爷", "耶", "馬", "马", "𠂇")) {
            assertThat(compositions.of(character)?.character?.character).isEqualTo(character)
        }
    }

    @Test
    fun `other text has no composition`() = runTest {
        for (text in listOf("", "a", "あ", "妈妈", "龘", "𠀀", "～", "\t", "\n")) {
            assertThat(compositions.of(text)).isNull()
        }
    }

    @Test
    fun `a table that cannot be read gives nothing`() = runTest {
        assertThat(CharacterCompositions { throw IOException("gone") }.of("妈")).isNull()
        assertThat(CharacterCompositions { ByteArray(0) }.of("妈")).isNull()
    }
}
