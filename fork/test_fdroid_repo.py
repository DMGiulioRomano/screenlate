"""Tests for fdroid_repo.py and the settings in fork/fdroid. Run: python3 -m unittest discover -s fork"""

import base64
import contextlib
import hashlib
import io
import json
import os
import re
import stat
import subprocess
import sys
import tempfile
import unittest
import urllib.error
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parent))
import fdroid_repo as fr

COMMIT = "30816b762f0e4c1d9a7b5e3c8f6d2a1b4c9e7f50"
KEY = "e62f2480913aac5dc10276cf7cd15a4b9ee2726a14fab26da89e2eeee7181b22"
OTHER_KEY = "20b7d9c9d1320be02226842591e05afa4e8486036c76304d5a56a7b8cb720343"

# What the runner's apksigner and aapt2 print.
SIGNED = f"""V3.0 Signer: certificate DN: CN=Screenlate Offline
V3.0 Signer: certificate SHA-256 digest: {KEY}
V3.0 Signer: certificate SHA-1 digest: 224979758ab926ee9fea86d12a48c759aaca13e1
"""
BADGING = (
    "package: name='io.github.dmgiulioromano.screenlate' versionCode='102001601' "
    "versionName='1.2.0-offline-1601-30816b76' platformBuildVersionName='17' compileSdkVersion='37'\n"
    "minSdkVersion:'24'\n"
)


def run(number=1, **changes):
    fields = {
        "id": 1000 + number,
        "run_number": number,
        "head_sha": COMMIT,
        "head_branch": "main",
        "event": "push",
        "status": "completed",
        "conclusion": "success",
    }
    return fields | changes


def artifact(**changes):
    return {"id": 1, "name": "screenlate-offline-30816b7", "expired": False} | changes


def index(*codes, package=None, address=None, sha256="aa"):
    versions = {
        str(code): {"manifest": {"versionCode": code}, "file": {"name": f"/app_{code}.apk", "sha256": sha256}}
        for code in codes
    }
    return {
        "repo": {"address": address or fr.setting("repo_url")},
        "packages": {package or fr.package(): {"versions": versions}},
    }


class Refusals(unittest.TestCase):
    def assertRefused(self, words, function, *args, **kwargs):
        with self.assertRaises(fr.Refused) as raised:
            function(*args, **kwargs)
        self.assertIn(words, str(raised.exception))


class SettingsTest(Refusals):
    def test_the_certificate_and_the_address_are_in_the_repository(self):
        self.assertEqual(fr.apk_certificate(), KEY)
        self.assertEqual(fr.package(), "io.github.dmgiulioromano.screenlate")
        self.assertTrue(fr.setting("repo_url").startswith("https://"))
        # The F-Droid client opens a tapped address as an archive when it ends like this.
        self.assertTrue(fr.setting("repo_url").endswith("/fdroid/repo"))

    def test_the_package_is_the_one_of_the_app(self):
        gradle = (fr.HERE.parent / "app/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn(f'applicationId = "{fr.package()}"', gradle)

    def test_no_secret_is_written_in_the_settings(self):
        config = (fr.SETTINGS / "config.yml").read_text(encoding="utf-8")
        for key in ("keystore", "keystorepass", "keypass", "repo_keyalias"):
            self.assertRegex(config, rf"(?m)^{key}: {{env: [A-Z_]+}}$")

    def test_a_missing_setting_is_refused(self):
        self.assertRefused("no_such_key", fr.setting, "no_such_key")

    def test_the_page_of_the_app_fits_the_limits_in_both_languages(self):
        for locale in ("en-US", "it-IT"):
            folder = fr.SETTINGS / "metadata" / fr.package() / locale
            for name, limit in {"title": 50, "short_description": 80, "full_description": 4000}.items():
                text = (folder / f"{name}.txt").read_text(encoding="utf-8").strip()
                self.assertTrue(0 < len(text) <= limit, f"{locale}/{name}: {len(text)}")

    def test_every_package_of_the_signing_job_is_pinned_by_hash(self):
        for name in ("requirements.txt", "requirements-build.txt"):
            text = (fr.SETTINGS / name).read_text(encoding="utf-8")
            entries = re.split(r"(?m)^(?=[a-z])", re.sub(r"(?m)^#.*\n", "", text))[1:]
            self.assertTrue(entries)
            for entry in entries:
                self.assertRegex(entry, r"^[\w.-]+==\S+ \\\n    --hash=sha256:[0-9a-f]{64}")


class FindTest(Refusals):
    def test_the_newest_successful_run_of_the_commit(self):
        runs = [run(3), run(5), run(4), run(6, conclusion="failure"), run(7, conclusion=None, status="in_progress")]
        self.assertEqual(fr.signed_run(runs, COMMIT)["run_number"], 5)

    def test_a_run_started_by_hand_counts_too(self):
        self.assertEqual(fr.signed_run([run(event="workflow_dispatch")], COMMIT)["run_number"], 1)

    def test_runs_of_other_commits_branches_and_events_do_not_count(self):
        for change in ({"head_sha": "f" * 40}, {"head_branch": "feat/x"}, {"event": "pull_request"}):
            self.assertRefused("no successful run", fr.signed_run, [run(**change)], COMMIT)

    def test_a_missing_run_says_what_to_do(self):
        self.assertRefused("Start Offline APK on main", fr.signed_run, [], COMMIT)
        self.assertRefused("Start Offline APK on main", fr.signed_run, [run(conclusion="cancelled")], COMMIT)

    def test_a_run_still_going_says_to_wait(self):
        runs = [run(1, conclusion="failure"), run(2, status="in_progress", conclusion=None)]
        self.assertRefused("still running", fr.signed_run, runs, COMMIT)

    def test_the_artifact_has_the_name_the_sign_job_gives_it(self):
        workflow = (fr.HERE.parent / ".github/workflows/offline-apk.yml").read_text(encoding="utf-8")
        self.assertIn('name="screenlate-offline-${GITHUB_SHA::7}"', workflow)
        found = fr.signed_artifact([artifact(name="unsigned"), artifact(id=2)], COMMIT)
        self.assertEqual((found["id"], found["name"]), (2, "screenlate-offline-30816b7"))

    def test_an_expired_or_missing_artifact_is_refused(self):
        self.assertRefused("expired", fr.signed_artifact, [artifact(expired=True)], COMMIT)
        self.assertRefused("holds no", fr.signed_artifact, [artifact(name="unsigned")], COMMIT)

    def find(self, main, runs):
        answers = {
            "commits/main": {"sha": main},
            "runs?": {"workflow_runs": runs},
            "/artifacts": {"artifacts": [artifact()]},
        }
        with mock.patch.object(fr, "github", lambda path: next(v for k, v in answers.items() if k in path)):
            return fr.find("owner/repo", COMMIT)

    def test_find_gives_the_run_and_the_name(self):
        self.assertEqual(self.find(COMMIT, [run(9)]), {"run": 1009, "name": "screenlate-offline-30816b7"})

    def test_an_old_start_is_refused_when_main_has_moved(self):
        self.assertRefused("main has moved", self.find, "f" * 40, [run()])


class CheckTest(Refusals):
    def check(self, online=None, commit=COMMIT, signed=SIGNED, badging=BADGING):
        answers = {"apksigner": signed, "aapt2": badging}
        with (
            mock.patch.object(fr, "tool", lambda name, *args: answers[name]),
            mock.patch.object(fr, "online_code", lambda: online),
        ):
            return fr.check(Path("app.apk"), commit)

    def test_the_first_publication(self):
        self.assertEqual(self.check(), {"code": 102001601, "version": "1.2.0-offline-1601-30816b76"})

    def test_a_newer_version_is_accepted(self):
        self.assertEqual(self.check(online=102001600)["code"], 102001601)

    def test_the_same_or_an_older_version_is_refused(self):
        for online in (102001601, 102001602):
            self.assertRefused("not above", self.check, online=online)

    def test_another_key_is_refused(self):
        self.assertRefused("not the fork's key", self.check, signed=SIGNED.replace(KEY, OTHER_KEY))

    def test_a_second_signer_is_refused(self):
        two = SIGNED + SIGNED.replace(KEY, OTHER_KEY)
        self.assertRefused("not the fork's key", self.check, signed=two)

    def test_an_output_without_certificates_is_refused(self):
        self.assertRefused("not the fork's key", self.check, signed="Verifies\n")

    def test_the_output_of_older_build_tools_is_read_too(self):
        self.assertTrue(self.check(signed=f"Signer #1 certificate SHA-256 digest: {KEY}\n"))

    def test_an_apk_of_another_commit_or_app_is_refused(self):
        self.assertRefused("commit", self.check, commit="f" * 40)
        self.assertRefused("package", self.check, badging=BADGING.replace("screenlate'", "other'"))
        self.assertRefused("commit", self.check, badging=BADGING.replace("-30816b76'", "'"))

    def test_an_unreadable_badging_is_refused(self):
        self.assertRefused("aapt2", self.check, badging="error\n")


class OnlineTest(Refusals):
    def online(self, answer):
        def urlopen(request, timeout):
            self.assertTrue(request.full_url.startswith(fr.setting("repo_url") + "/index-v2.json?"))
            if isinstance(answer, Exception):
                raise answer
            return io.BytesIO(answer)

        with mock.patch("urllib.request.urlopen", urlopen):
            return fr.online_code()

    def test_the_highest_version_online(self):
        self.assertEqual(self.online(json.dumps(index(102001590, 102001601)).encode()), 102001601)

    def test_no_archive_yet(self):
        self.assertIsNone(self.online(urllib.error.HTTPError("", 404, "Not Found", {}, None)))

    def test_any_other_failure_is_not_taken_for_an_empty_archive(self):
        for failure in (
            urllib.error.HTTPError("", 503, "Unavailable", {}, None),
            urllib.error.URLError("no route"),
            TimeoutError(),
            b"<html>",
            b"{}",
            json.dumps(index()).encode(),
            json.dumps(index(5, package="another.app")).encode(),
        ):
            self.assertRefused("cannot tell which version is online", self.online, failure)


class BuildTest(Refusals):
    SECRETS = {
        "FDROID_KEYSTORE_BASE64": base64.b64encode(b"a key").decode(),
        "FDROID_KEYSTORE_PASSWORD": "secret-password",
        "FDROID_KEY_ALIAS": "index-key",
    }

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.apk = self.folder / "in.apk"
        self.apk.write_bytes(b"an apk")
        self.sha256 = hashlib.sha256(b"an apk").hexdigest()

    def build(self, secrets=None, made=None, update=None, fingerprints=("ab" * 32, "ab" * 32)):
        """Builds with fdroidserver, keytool and the SDK replaced; keeps what the fake `fdroid update` saw in self.seen."""
        made = made or index(102001601, sha256=self.sha256)
        fingerprints = iter(fingerprints)

        def fdroid(work, environment):
            key = Path(environment["FDROID_KEYSTORE"])
            self.seen = {
                "key": key.read_bytes(),
                "mode": stat.S_IMODE(key.stat().st_mode),
                "path": key,
                "apks": [file.name for file in (work / "repo").iterdir()],
                "environment": environment,
            }
            if update:
                update()
            (work / "repo/index-v2.json").write_text(json.dumps(made))
            (work / "repo/status").mkdir()
            (work / "tmp").mkdir()

        environment = self.SECRETS if secrets is None else secrets
        with (
            mock.patch.dict(os.environ, environment, clear=True),
            mock.patch.object(fr, "tool", lambda name, *args: BADGING),
            mock.patch.object(fr, "fdroid_update", fdroid),
            mock.patch.object(fr, "certificate_fingerprint", lambda *args: next(fingerprints)),
        ):
            return fr.build(self.apk, self.folder / "site", self.folder)

    def test_the_site_holds_the_archive_and_no_key(self):
        self.assertEqual(self.build(), {"fingerprint": "AB" * 32})
        site = self.folder / "site"
        self.assertEqual([path.name for path in site.iterdir()], ["fdroid"])
        names = sorted(path.name for path in (site / "fdroid/repo").iterdir())
        self.assertEqual(names, ["index-v2.json", "io.github.dmgiulioromano.screenlate_102001601.apk"])
        self.assertEqual(self.seen["apks"], ["io.github.dmgiulioromano.screenlate_102001601.apk"])

    def test_the_key_is_private_while_it_is_used_and_gone_after(self):
        self.build()
        self.assertEqual((self.seen["key"], self.seen["mode"]), (b"a key", 0o600))
        self.assertNotIn("FDROID_KEYSTORE_BASE64", self.seen["environment"])
        self.assertFalse(self.seen["path"].exists())

    def test_the_key_is_gone_after_a_failure_too(self):
        def fail():
            raise subprocess.CalledProcessError(1, "fdroid")

        with self.assertRaises(subprocess.CalledProcessError):
            self.build(update=fail)
        self.assertFalse(self.seen["path"].exists())

    def test_missing_secrets_are_named(self):
        self.assertRefused("FDROID_KEYSTORE_BASE64, FDROID_KEYSTORE_PASSWORD, FDROID_KEY_ALIAS", self.build, secrets={})
        # GitHub gives a secret that does not exist as an empty string.
        self.assertRefused(
            "missing from the repository: FDROID_KEY_ALIAS.", self.build, secrets=self.SECRETS | {"FDROID_KEY_ALIAS": ""}
        )

    def test_a_keystore_that_is_not_base64_is_refused_without_showing_it(self):
        with self.assertRaises(fr.Refused) as raised:
            self.build(secrets=self.SECRETS | {"FDROID_KEYSTORE_BASE64": "not*base64"})
        self.assertIn("FDROID_KEYSTORE_BASE64", str(raised.exception))
        self.assertNotIn("not*base64", str(raised.exception))

    def test_a_base64_text_in_lines_is_read(self):
        wrapped = base64.encodebytes(b"a key " * 40).decode()
        self.build(secrets=self.SECRETS | {"FDROID_KEYSTORE_BASE64": wrapped})
        self.assertEqual(self.seen["key"], b"a key " * 40)

    def test_an_index_that_does_not_hold_just_this_apk_is_refused(self):
        for made in (
            index(sha256=self.sha256),
            index(102001600, 102001601, sha256=self.sha256),
            index(102001600, sha256=self.sha256),
            index(102001601, sha256="bb"),
            index(102001601, package="another.app", sha256=self.sha256),
            index(102001601, address="https://example.com/fdroid/repo", sha256=self.sha256),
        ):
            self.assertRefused("index", self.build, made=made)
            self.assertFalse((self.folder / "site").exists())

    def test_an_index_signed_with_another_key_is_refused(self):
        self.assertRefused("signed", self.build, fingerprints=("ab" * 32, "cd" * 32))


class MainTest(unittest.TestCase):
    def test_a_refusal_is_an_error_of_the_workflow(self):
        output = io.StringIO()
        with (
            mock.patch.object(fr, "find", side_effect=fr.Refused("main has moved")),
            contextlib.redirect_stdout(output),
        ):
            self.assertEqual(fr.main(["find", "--repository", "o/r", "--commit", COMMIT]), 1)
        self.assertEqual(output.getvalue(), "::error::main has moved\n")

    def test_the_answers_become_outputs_of_the_step(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "output"
            with (
                mock.patch.object(fr, "find", return_value={"run": 7, "name": "x"}),
                mock.patch.dict(os.environ, {"GITHUB_OUTPUT": str(path)}),
                contextlib.redirect_stdout(io.StringIO()),
            ):
                self.assertEqual(fr.main(["find", "--repository", "o/r", "--commit", COMMIT]), 0)
            self.assertEqual(path.read_text(), "run=7\nname=x\n")


class WorkflowTest(unittest.TestCase):
    """The limits of the workflow that a later change could loosen by mistake."""

    def setUp(self):
        self.text = (fr.HERE.parent / ".github/workflows/fdroid-repo.yml").read_text(encoding="utf-8")
        self.jobs = dict(re.findall(r"(?ms)^  (\w+):\n(.*?)(?=^  \w+:\n|\Z)", self.text.split("\njobs:\n")[1]))

    def test_it_only_starts_by_hand(self):
        self.assertIn("\non:\n  workflow_dispatch:\n\n", self.text)

    def test_the_key_of_the_index_is_only_where_the_index_is_signed(self):
        self.assertEqual(sorted(self.jobs), ["apk", "deploy", "index"])
        self.assertEqual([name for name, job in self.jobs.items() if "secrets." in job], ["index"])
        self.assertNotIn("OFFLINE_", self.text)

    def test_only_the_last_job_can_write(self):
        self.assertIn("\npermissions: {}\n", self.text)
        self.assertEqual([name for name, job in self.jobs.items() if ": write" in job], ["deploy"])


if __name__ == "__main__":
    unittest.main()
