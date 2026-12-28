#!/usr/bin/env python3
"""Keep of makemeahanzi's dictionary.txt only what the popup shows about how a character is composed.

Usage: python3 character_compositions.py dictionary.txt character-compositions.tsv

The Gradle build runs this on the file it downloads (see dictionary/api/build.gradle.kts). dictionary.txt has one JSON
object per line; the result has one line per character with the tab-separated FIELDS, sorted by the bytes of the
character so that the app finds one without reading the rest (CharacterCompositions.kt). A missing value is empty.
"""

import json
import sys
from pathlib import Path

# "parts" are the characters of the decomposition in writing order, a repeated one as often as it is written, with
# UNKNOWN at the end where the decomposition has other parts as well. "type" is one of TYPES. "hint" is the explanation
# or, where a part gives the meaning and another the sound, that meaning.
FIELDS = ("character", "pinyin", "definition", "radical", "parts", "type", "semantic", "phonetic", "hint")
TYPES = {"pictographic": "p", "ideographic": "i", "pictophonetic": "s"}

# Placeholder of a part that has no character of its own.
UNKNOWN = "？"


def is_layout(character):
    """Whether this is an ideographic description character, which places the parts."""
    return "\u2ff0" <= character <= "\u2fff" or character == "\u31ef"


def text(value):
    return " ".join((value or "").split())


def one_character(value, name, owner):
    value = text(value)
    if value == UNKNOWN:
        return ""
    if len(value) > 1:
        raise ValueError(f"{name} of {owner} is not one character: {value!r}")
    return value


def row(entry):
    character = entry["character"]
    if len(character) != 1:
        raise ValueError(f"not one character: {character!r}")
    etymology = entry.get("etymology") or {}
    kind = etymology.get("type")
    if kind is not None and kind not in TYPES:
        raise ValueError(f"unknown type of {character}: {kind!r}")
    decomposition = text(entry.get("decomposition"))
    parts = "".join(part for part in decomposition if not is_layout(part) and part not in (UNKNOWN, character))
    if parts and UNKNOWN in decomposition:
        parts += UNKNOWN
    return {
        "character": character,
        "pinyin": " ".join(text(reading) for reading in entry.get("pinyin") or []),
        "definition": text(entry.get("definition")),
        "radical": one_character(entry.get("radical"), "radical", character),
        "parts": parts,
        "type": TYPES.get(kind, ""),
        "semantic": one_character(etymology.get("semantic"), "semantic", character),
        "phonetic": one_character(etymology.get("phonetic"), "phonetic", character),
        "hint": text(etymology.get("hint")),
    }


def table(lines):
    rows = {}
    for line in lines:
        if not line.strip():
            continue
        values = row(json.loads(line))
        if values["character"] in rows:
            raise ValueError(f"{values['character']} is there twice")
        rows[values["character"]] = "\t".join(values[field] for field in FIELDS)
    if not rows:
        raise ValueError("the dictionary is empty")
    return sorted(rows.values(), key=str.encode)


def main(arguments):
    source, target = map(Path, arguments)
    with source.open(encoding="utf-8") as lines:
        result = table(lines)
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes("".join(line + "\n" for line in result).encode())


if __name__ == "__main__":
    main(sys.argv[1:])
