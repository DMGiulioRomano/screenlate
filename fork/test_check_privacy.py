"""Tests for check_privacy.py. Run: python3 -m unittest discover -s fork"""

import io
import json
import struct
import sys
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import check_privacy as cp

NAME = 0x01010003  # android:name


def axml(elements):
    """A minimal binary AndroidManifest.xml: `elements` are (tag, {attribute: value}); attribute 'name' is android:name."""
    pool = ["name"]  # Index 0 is mapped to android:name by the resource map.

    def index(text):
        if text not in pool:
            pool.append(text)
        return pool.index(text)

    body = b""
    for tag, attributes in elements:
        encoded = b"".join(
            struct.pack("<iiiHBBi", -1, index(key), index(value), 8, 0, 3, index(value)) for key, value in attributes.items()
        )
        body += struct.pack("<HHI", 0x102, 16, 36 + len(encoded)) + struct.pack("<ii", 1, -1)
        body += struct.pack("<iiHHHHHH", -1, index(tag), 20, 20, len(attributes), 0, 0, 0) + encoded
    data, offsets = b"", []
    for text in pool:
        offsets.append(len(data))
        raw = text.encode("utf-16le")
        data += struct.pack("<H", len(raw) // 2) + raw + b"\0\0"
    data += b"\0" * (-len(data) % 4)
    start = 28 + 4 * len(pool)
    strings = struct.pack("<HHI5I", 1, 28, start + len(data), len(pool), 0, 0, start, 0)
    strings += struct.pack("<%dI" % len(pool), *offsets) + data
    resources = struct.pack("<HHII", 0x180, 8, 12, NAME)
    content = strings + resources + body
    return struct.pack("<HHI", 3, 8, 8 + len(content)) + content


def apk(permissions=(), components=(), dex=b"dex\n035\0", files=(), manifest=None):
    elements = [("manifest", {"package": "example.app"})]
    elements += [("uses-permission", {"name": p}) for p in permissions]
    elements += [("provider", {"name": c}) for c in components]
    stream = io.BytesIO()
    with zipfile.ZipFile(stream, "w") as archive:
        archive.writestr("AndroidManifest.xml", axml(elements) if manifest is None else manifest)
        if dex is not None:
            archive.writestr("classes.dex", dex)
        for name in files:
            archive.writestr(name, b"x")
    stream.seek(0)
    return stream


RULES = {
    "allowed_permissions": ["android.permission.CAMERA", "${applicationId}.PRIVATE"],
    "forbidden_components": ["com.google.mlkit."],
    "forbidden_code": ["Lcom/google/mlkit/"],
    "forbidden_strings": ["firebaselogging.googleapis.com", "lens.example"],
    "forbidden_files": ["lib/*/libmlkit*"],
    "known": {},
}


def rules(**changes):
    return {**json.loads(json.dumps(RULES)), **changes}


class FindingsTest(unittest.TestCase):
    def test_a_clean_apk_has_no_findings(self):
        self.assertEqual(cp.findings(apk(["android.permission.CAMERA", "example.app.PRIVATE"]), RULES), set())

    def test_a_permission_outside_the_list_is_found(self):
        self.assertEqual(
            cp.findings(apk(["android.permission.INTERNET"]), RULES), {"permission:android.permission.INTERNET"}
        )

    def test_components_code_strings_and_files_are_found(self):
        found = cp.findings(
            apk(
                components=["com.google.mlkit.common.Init"],
                dex=b"dex\n035\0 Lcom/google/mlkit/vision/A; https://lens.example/v1",
                files=["lib/arm64-v8a/libmlkit_ocr.so"],
            ),
            RULES,
        )
        self.assertEqual(
            found,
            {
                "component:com.google.mlkit.",
                "code:Lcom/google/mlkit/",
                "string:lens.example",
                "file:lib/*/libmlkit*",
            },
        )

    def test_an_address_split_into_alternate_letters_is_found(self):
        # Google's transport library stores its address as two strings to be interleaved.
        address = "https://firebaselogging.googleapis.com/v0cc/log/batch"
        dex = b"dex\n035\0" + address[::2].encode() + b"\0" + address[1::2].encode()
        self.assertEqual(cp.findings(apk(dex=dex), RULES), {"string:firebaselogging.googleapis.com"})


class UnreadableApkTest(unittest.TestCase):
    def test_a_manifest_without_a_package_is_an_error(self):
        with self.assertRaises(cp.UnreadableApk):
            cp.findings(apk(manifest=axml([("application", {})])), RULES)

    def test_a_damaged_manifest_is_an_error(self):
        with self.assertRaises(cp.UnreadableApk):
            cp.findings(apk(manifest=b"\0" * 64), RULES)

    def test_an_apk_without_code_is_an_error(self):
        with self.assertRaises(cp.UnreadableApk):
            cp.findings(apk(dex=None), RULES)


class VerdictTest(unittest.TestCase):
    def test_known_findings_pass(self):
        verdict = cp.judge({"code:A"}, rules(known={"code:A": "step 2"}))
        self.assertTrue(verdict.passed)
        self.assertEqual(verdict.known, ["code:A"])

    def test_a_new_finding_fails(self):
        verdict = cp.judge({"code:A", "code:B"}, rules(known={"code:A": "step 2"}))
        self.assertFalse(verdict.passed)
        self.assertEqual(verdict.new, ["code:B"])

    def test_a_known_finding_that_is_gone_must_leave_the_list(self):
        verdict = cp.judge(set(), rules(known={"code:A": "step 2"}))
        self.assertFalse(verdict.passed)
        self.assertEqual(verdict.gone, ["code:A"])


class RulesFileTest(unittest.TestCase):
    def test_the_rules_of_the_repository_are_complete(self):
        loaded = cp.load_rules(Path(__file__).parent / "privacy-rules.json")
        self.assertNotIn("android.permission.INTERNET", loaded["allowed_permissions"])
        for finding, reason in loaded["known"].items():
            self.assertRegex(finding, r"^(permission|component|code|string|file):.+")
            self.assertTrue(reason)


if __name__ == "__main__":
    unittest.main()
