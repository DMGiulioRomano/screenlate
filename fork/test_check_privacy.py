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

NAME, VALUE = 0x01010003, 0x01010024  # android:name, android:value


def axml(elements):
    """A minimal binary AndroidManifest.xml: `elements` are (tag, {attribute: value}[, children]).

    The attributes 'name' and 'value' are the ones of android; a value is a string or a boolean.
    """
    pool = ["name", "value"]  # The resource map tells the android attributes at these places.

    def index(text):
        if text not in pool:
            pool.append(text)
        return pool.index(text)

    def attribute(key, value):
        if isinstance(value, bool):
            return struct.pack("<iiiHBBi", -1, index(key), -1, 8, 0, 0x12, -1 if value else 0)
        return struct.pack("<iiiHBBi", -1, index(key), index(value), 8, 0, 3, index(value))

    def element(tag, attributes, children=()):
        encoded = b"".join(attribute(key, value) for key, value in attributes.items())
        start = struct.pack("<HHI", 0x102, 16, 36 + len(encoded)) + struct.pack("<ii", 1, -1)
        start += struct.pack("<iiHHHHHH", -1, index(tag), 20, 20, len(attributes), 0, 0, 0) + encoded
        end = struct.pack("<HHIiiii", 0x103, 16, 24, 1, -1, -1, index(tag))
        return start + b"".join(element(*child) for child in children) + end

    body = b"".join(element(*each) for each in elements)
    data, offsets = b"", []
    for text in pool:
        offsets.append(len(data))
        raw = text.encode("utf-16le")
        data += struct.pack("<H", len(raw) // 2) + raw + b"\0\0"
    data += b"\0" * (-len(data) % 4)
    start = 28 + 4 * len(pool)
    strings = struct.pack("<HHI5I", 1, 28, start + len(data), len(pool), 0, 0, start, 0)
    strings += struct.pack("<%dI" % len(pool), *offsets) + data
    resources = struct.pack("<HHIII", 0x180, 8, 16, NAME, VALUE)
    content = strings + resources + body
    return struct.pack("<HHI", 3, 8, 8 + len(content)) + content


def apk(permissions=(), components=(), dex=b"dex\n035\0", files=(), manifest=None, metadata=None, startup=()):
    """`metadata` is the application's, {name: value}; `startup` names what androidx.startup runs."""
    if metadata is None:
        metadata = {"example.Browsing": False, "example.OptOut": True}
    application = [("meta-data", {"name": name, "value": value}) for name, value in metadata.items()]
    application += [("provider", {"name": c}) for c in components]
    initializers = [("meta-data", {"name": name, "value": "androidx.startup"}) for name in startup]
    application.append(("provider", {"name": "androidx.startup.InitializationProvider"}, initializers))
    children = [("uses-permission", {"name": p}) for p in permissions] + [("application", {}, application)]
    elements = [("manifest", {"package": "example.app"}, children)]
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
    "forbidden_metadata": ["example.FontInitializer"],
    "required_metadata": {"example.Browsing": False, "example.OptOut": True},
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


class MetadataTest(unittest.TestCase):
    def test_a_missing_setting_is_found(self):
        self.assertEqual(
            cp.findings(apk(metadata={}), RULES), {"missing:example.Browsing=false", "missing:example.OptOut=true"}
        )

    def test_a_setting_with_the_wrong_value_is_found(self):
        metadata = {"example.Browsing": True, "example.OptOut": True}
        self.assertEqual(cp.findings(apk(metadata=metadata), RULES), {"missing:example.Browsing=false"})

    def test_a_setting_written_as_text_is_found(self):
        # Android reads a boolean only from a boolean: a text leaves the default.
        metadata = {"example.Browsing": "false", "example.OptOut": True}
        self.assertEqual(cp.findings(apk(metadata=metadata), RULES), {"missing:example.Browsing=false"})

    def test_a_setting_outside_the_application_is_found(self):
        setting = ("meta-data", {"name": "example.Browsing", "value": False})
        opt_out = ("meta-data", {"name": "example.OptOut", "value": True})
        application = ("application", {}, [("provider", {"name": "example.Provider"}, [setting]), opt_out])
        manifest = axml([("manifest", {"package": "example.app"}, [application])])
        self.assertEqual(cp.findings(apk(manifest=manifest), RULES), {"missing:example.Browsing=false"})

    def test_an_initializer_that_must_not_run_is_found(self):
        self.assertEqual(
            cp.findings(apk(startup=["example.Other", "example.FontInitializer"]), RULES),
            {"metadata:example.FontInitializer"},
        )

    def test_the_report_says_how_to_fix_a_missing_setting(self):
        verdict = cp.judge({"missing:example.Browsing=false"}, RULES)
        self.assertFalse(verdict.passed)
        self.assertIn("put back in the manifest", cp.report(verdict, RULES))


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
            # A `missing` or `metadata` finding is never one to live with: a line in the manifest settles it.
            self.assertRegex(finding, r"^(permission|component|code|string|file):.+")
            self.assertTrue(reason)

    def test_play_services_is_never_asked_for_anything(self):
        loaded = cp.load_rules(Path(__file__).parent / "privacy-rules.json")
        self.assertEqual(
            loaded["required_metadata"],
            {"android.webkit.WebView.EnableSafeBrowsing": False, "android.webkit.WebView.MetricsOptOut": True},
        )
        self.assertIn("androidx.emoji2.text.EmojiCompatInitializer", loaded["forbidden_metadata"])


if __name__ == "__main__":
    unittest.main()
