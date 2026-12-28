import json
import tempfile
import unittest
from pathlib import Path

import character_compositions as compositions


def entry(character, decomposition="？", **fields):
    return {"character": character, "decomposition": decomposition, "pinyin": [], "radical": character, "matches": [], **fields}


def table(*entries):
    return compositions.table(json.dumps(item, ensure_ascii=False) for item in entries)


def fields(line):
    return dict(zip(compositions.FIELDS, line.split("\t"), strict=True))


class CharacterCompositionsTest(unittest.TestCase):
    def test_meaning_and_sound(self):
        [line] = table(entry(
            "妈", "⿰女马", pinyin=["mā"], definition="mother, mama", radical="女",
            etymology={"type": "pictophonetic", "semantic": "女", "phonetic": "马", "hint": "woman"},
        ))
        self.assertEqual(fields(line), {
            "character": "妈", "pinyin": "mā", "definition": "mother, mama", "radical": "女", "parts": "女马",
            "type": "s", "semantic": "女", "phonetic": "马", "hint": "woman",
        })

    def test_nested_and_repeated_parts_without_the_layout(self):
        [line] = table(entry("森", "⿱木⿰木木"))
        self.assertEqual(fields(line)["parts"], "木木木")

    def test_unknown_parts_mark_the_known_ones_as_incomplete(self):
        [line] = table(entry("凸", "⿱⿰？？一"))
        self.assertEqual(fields(line)["parts"], "一？")
        [line] = table(entry("人", "？"))
        self.assertEqual(fields(line)["parts"], "")

    def test_an_unknown_role_is_missing(self):
        [line] = table(entry("膃", "⿰⺼？", etymology={"type": "pictophonetic", "semantic": "？", "phonetic": "？"}))
        self.assertEqual(fields(line)["semantic"], "")
        self.assertEqual(fields(line)["phonetic"], "")

    def test_a_character_is_not_a_part_of_itself(self):
        [line] = table(entry("一", "一"))
        self.assertEqual(fields(line)["parts"], "")

    def test_missing_data_stays_empty(self):
        [line] = table({"character": "丨", "decomposition": "？", "pinyin": [], "radical": "丨", "etymology": None})
        self.assertEqual(fields(line), {
            "character": "丨", "pinyin": "", "definition": "", "radical": "丨", "parts": "",
            "type": "", "semantic": "", "phonetic": "", "hint": "",
        })

    def test_an_empty_hint_is_missing(self):
        [line] = table(entry("人", etymology={"type": "pictographic", "hint": None}))
        self.assertEqual((fields(line)["type"], fields(line)["hint"]), ("p", ""))

    def test_white_space_is_single_spaces(self):
        [line] = table(entry(
            "瓣", pinyin=["bàn"], definition=" petal;\tsegment\u00a0 ",
            etymology={"type": "pictophonetic", "semantic": "瓜", "phonetic": "\n\n辡", "hint": "a\u00a0melon"},
        ))
        self.assertEqual(
            (fields(line)["definition"], fields(line)["phonetic"], fields(line)["hint"]), ("petal; segment", "辡", "a melon"),
        )

    def test_several_readings_are_separated_by_spaces(self):
        [line] = table(entry("了", pinyin=["le", "liǎo"]))
        self.assertEqual(fields(line)["pinyin"], "le liǎo")

    def test_lines_are_in_the_order_of_their_bytes(self):
        lines = table(entry("𠂇"), entry("马"), entry("⺀"), entry("女"), entry("～"))
        self.assertEqual([line[0] for line in lines], ["⺀", "女", "马", "～", "𠂇"])
        self.assertEqual(lines, sorted(lines, key=str.encode))

    def test_unexpected_data_stops_the_build(self):
        with self.assertRaisesRegex(ValueError, "type"):
            table(entry("女", etymology={"type": "phonosemantic"}))
        with self.assertRaisesRegex(ValueError, "twice"):
            table(entry("女"), entry("女"))
        with self.assertRaisesRegex(ValueError, "one character"):
            table(entry("女马"))
        with self.assertRaisesRegex(ValueError, "one character"):
            table(entry("女", radical="女马"))
        with self.assertRaisesRegex(ValueError, "empty"):
            table()

    def test_the_command_writes_the_table(self):
        with tempfile.TemporaryDirectory() as folder:
            source, target = Path(folder, "dictionary.txt"), Path(folder, "out", "table.tsv")
            source.write_text(json.dumps(entry("女", pinyin=["nǚ"], definition="woman")) + "\n", encoding="utf-8")
            compositions.main([str(source), str(target)])
            self.assertEqual(target.read_bytes().decode(), "女\tnǚ\twoman\t女\t\t\t\t\t\n")


if __name__ == "__main__":
    unittest.main()
