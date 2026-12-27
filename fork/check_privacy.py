#!/usr/bin/env python3
"""Fails when an APK holds network access, proprietary recognition or telemetry that privacy-rules.json does not list as known.

It also fails when the manifest lacks a setting that keeps Google Play Services from connecting on the app's behalf.

Usage: python3 fork/check_privacy.py app.apk [--rules fork/privacy-rules.json] [--summary summary.md]

The list of known findings can only shrink: a new finding fails the check, and so does a known one that is gone until it is
removed from the list. An APK that cannot be read fails too. Only the standard library is used.
"""

import argparse
import fnmatch
import json
import re
import struct
import sys
import zipfile
from pathlib import Path
from typing import NamedTuple

STRING_POOL, RESOURCE_MAP, START_ELEMENT, END_ELEMENT = 0x0001, 0x0180, 0x0102, 0x0103
TYPE_STRING, TYPE_BOOLEAN = 0x03, 0x12
ATTRIBUTES = {0x01010003: "name", 0x01010024: "value"}
COMPONENTS = {"activity", "activity-alias", "provider", "receiver", "service"}
PERMISSIONS = {"uses-permission", "uses-permission-sdk-23"}

# Shorter halves could turn up in unrelated strings.
MIN_SPLIT_LENGTH = 16


class UnreadableApk(Exception):
    """The check cannot tell what the APK holds."""


class Element(NamedTuple):
    tag: str
    attributes: dict
    parent: str | None


class Verdict(NamedTuple):
    known: list
    new: list
    gone: list

    @property
    def passed(self):
        return not self.new and not self.gone


def _strings(data, position, header_size):
    count, _, flags, start, _ = struct.unpack_from("<5I", data, position + 8)
    utf8 = bool(flags & 0x100)

    def length8(at):
        first = data[at]
        return (((first & 0x7F) << 8) | data[at + 1], at + 2) if first & 0x80 else (first, at + 1)

    result = []
    for offset in struct.unpack_from("<%dI" % count, data, position + header_size):
        at = position + start + offset
        if utf8:
            _, at = length8(at)
            size, at = length8(at)
            result.append(data[at : at + size].decode("utf-8", "replace"))
        else:
            (size,) = struct.unpack_from("<H", data, at)
            at += 2
            if size & 0x8000:
                size = ((size & 0x7FFF) << 16) | struct.unpack_from("<H", data, at)[0]
                at += 2
            result.append(data[at : at + 2 * size].decode("utf-16le", "replace"))
    return result


def manifest_elements(data):
    """The tags of a binary AndroidManifest.xml, with the attributes that are a string or a boolean."""
    strings, resources, elements, open_tags = [], (), [], []
    position = 8
    while position + 8 <= len(data):
        kind, header_size, size = struct.unpack_from("<HHI", data, position)
        if size < 8:
            raise UnreadableApk("damaged manifest")
        if kind == STRING_POOL:
            strings = _strings(data, position, header_size)
        elif kind == RESOURCE_MAP:
            resources = struct.unpack_from("<%dI" % ((size - header_size) // 4), data, position + header_size)
        elif kind == START_ELEMENT:
            _, tag, first, stride, count = struct.unpack_from("<iiHHH", data, position + 16)
            attributes = {}
            for number in range(count):
                _, key, _, _, _, value_type, value = struct.unpack_from(
                    "<iiiHBBi", data, position + 16 + first + number * stride
                )
                # Shrunk manifests may leave the names out of the strings; the resource id always tells the attribute.
                name = ATTRIBUTES.get(resources[key]) if key < len(resources) else None
                if value_type == TYPE_STRING:
                    attributes[name or strings[key]] = strings[value]
                elif value_type == TYPE_BOOLEAN:
                    attributes[name or strings[key]] = value != 0
            elements.append(Element(strings[tag], attributes, open_tags[-1] if open_tags else None))
            open_tags.append(strings[tag])
        elif kind == END_ELEMENT:
            open_tags.pop()
        position += size
    return elements


def _holds(code, text):
    if text.encode() in code:
        return True
    # Google's transport library keeps its address as two strings with alternate letters.
    return len(text) >= MIN_SPLIT_LENGTH and text[::2].encode() in code and text[1::2].encode() in code


def findings(apk, rules):
    """What of `rules` the APK (a path or a binary stream) breaks, as `kind:detail` strings."""
    try:
        with zipfile.ZipFile(apk) as archive:
            names = archive.namelist()
            elements = manifest_elements(archive.read("AndroidManifest.xml"))
            code = b"\0".join(archive.read(name) for name in names if re.fullmatch(r"classes\d*\.dex", name))
    except (zipfile.BadZipFile, KeyError, IndexError, struct.error, OSError) as error:
        raise UnreadableApk(f"cannot read the APK: {error!r}") from error

    package = next((element.attributes.get("package") for element in elements if element.tag == "manifest"), None)
    if not package:
        raise UnreadableApk("the manifest names no package")
    if not code:
        raise UnreadableApk("the APK holds no code")

    allowed = {name.replace("${applicationId}", package) for name in rules["allowed_permissions"]}
    asked = {element.attributes.get("name", "?") for element in elements if element.tag in PERMISSIONS}
    components = [element.attributes.get("name", "") for element in elements if element.tag in COMPONENTS]
    metadata = [element for element in elements if element.tag == "meta-data"]
    named = {element.attributes.get("name") for element in metadata}
    # Android reads these settings from the application's own meta-data only.
    settings = {e.attributes.get("name"): e.attributes.get("value") for e in metadata if e.parent == "application"}

    found = {f"permission:{name}" for name in asked - allowed}
    found |= {f"component:{p}" for p in rules["forbidden_components"] if any(name.startswith(p) for name in components)}
    found |= {f"code:{prefix}" for prefix in rules["forbidden_code"] if prefix.encode() in code}
    found |= {f"string:{text}" for text in rules["forbidden_strings"] if _holds(code, text)}
    found |= {f"file:{pattern}" for pattern in rules["forbidden_files"] if fnmatch.filter(names, pattern)}
    found |= {f"metadata:{name}" for name in rules["forbidden_metadata"] if name in named}
    found |= {
        f"missing:{name}={json.dumps(value)}"
        for name, value in rules["required_metadata"].items()
        if settings.get(name) is not value
    }
    return found


def judge(found, rules):
    known = set(rules["known"])
    return Verdict(sorted(found & known), sorted(found - known), sorted(known - found))


def load_rules(path):
    return json.loads(Path(path).read_text(encoding="utf-8"))


def report(verdict, rules):
    lines = [f"## Privacy check: {'passed' if verdict.passed else 'FAILED'}", ""]
    if verdict.new:
        lines += ["**New findings. Remove what brings them in; do not add them to the list:**", ""]
        lines += [f"- `{finding}`" for finding in verdict.new] + [""]
        if any(finding.startswith("missing:") for finding in verdict.new):
            lines += ["A `missing` setting must be put back in the manifest, as meta-data of the application.", ""]
    if verdict.gone:
        lines += ["**No longer in the APK. Delete them from `known` in `fork/privacy-rules.json`:**", ""]
        lines += [f"- `{finding}`" for finding in verdict.gone] + [""]
    if verdict.known:
        lines += [f"Still to remove ({len(verdict.known)}):", ""]
        lines += [f"- `{finding}` ({rules['known'][finding]})" for finding in verdict.known] + [""]
    elif verdict.passed:
        lines += ["No network access, proprietary recognition or telemetry was found.", ""]
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("apk")
    parser.add_argument("--rules", default=Path(__file__).parent / "privacy-rules.json")
    parser.add_argument("--summary", help="also append the report to this Markdown file")
    arguments = parser.parse_args()
    rules = load_rules(arguments.rules)
    try:
        verdict = judge(findings(arguments.apk, rules), rules)
    except UnreadableApk as error:
        print(f"Privacy check FAILED: {error}", file=sys.stderr)
        return 2
    text = report(verdict, rules)
    print(text)
    if arguments.summary:
        with open(arguments.summary, "a", encoding="utf-8") as summary:
            summary.write(text + "\n")
    return 0 if verdict.passed else 1


if __name__ == "__main__":
    sys.exit(main())
