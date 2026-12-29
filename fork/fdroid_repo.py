#!/usr/bin/env python3
"""Puts the signed APK of main in the fork's F-Droid archive. .github/workflows/fdroid-repo.yml runs the three steps:

  find   which run of Offline APK holds the signed APK of the current commit of main
  check  the APK: its certificate, its package, its commit, and a version code above the one online
  build  the archive, with an index signed by a key of its own, as a folder for GitHub Pages

The settings of the archive and the page of the app are in fork/fdroid. This file uses the standard library, the Android
build tools and, in `build`, keytool and fdroidserver (fork/fdroid/requirements.txt).
"""

import argparse
import base64
import binascii
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
SETTINGS = HERE / "fdroid"
SECRETS = ("FDROID_KEYSTORE_BASE64", "FDROID_KEYSTORE_PASSWORD", "FDROID_KEY_ALIAS")


class Refused(Exception):
    """Nothing is published; the message says why and what to do."""


# Settings


def _value(path, key):
    values = re.findall(rf"^{key}: *(\S+)$", path.read_text(encoding="utf-8"), re.MULTILINE)
    if len(values) != 1:
        raise Refused(f"{path.name} must have one line `{key}: value`.")
    return values[0]


def setting(key):
    return _value(SETTINGS / "config.yml", key)


def package():
    """The application id: the name of the only file of metadata."""
    (path,) = (SETTINGS / "metadata").glob("*.yml")
    return path.stem


def apk_certificate():
    """The SHA-256 of the certificate that signs the APK. fdroidserver reads the same line and leaves other APKs out."""
    return _value(SETTINGS / "metadata" / f"{package()}.yml", "AllowedAPKSigningKeys")


# find


def github(path):
    result = subprocess.run(["gh", "api", path], capture_output=True, text=True)
    if result.returncode != 0:
        raise Refused(f"GitHub did not answer {path}: {result.stderr.strip()}")
    return json.loads(result.stdout)


def signed_run(runs, commit):
    ours = [
        run
        for run in runs
        if run["head_sha"] == commit and run["head_branch"] == "main" and run["event"] in ("push", "workflow_dispatch")
    ]
    successful = [run for run in ours if run["conclusion"] == "success"]
    if successful:
        return max(successful, key=lambda run: run["run_number"])
    if any(run["status"] != "completed" for run in ours):
        raise Refused(f"Offline APK is still running for {commit[:7]}. Wait for it to end, then start this workflow again.")
    raise Refused(
        f"Offline APK has no successful run for {commit[:7]}, the current commit of main. Start Offline APK on main from "
        "the Actions page, wait for it to end, then start this workflow again."
    )


def signed_artifact(artifacts, commit):
    name = f"screenlate-offline-{commit[:7]}"
    named = [artifact for artifact in artifacts if artifact["name"] == name]
    if not named:
        raise Refused(f"The run of Offline APK holds no {name}.")
    kept = [artifact for artifact in named if not artifact["expired"]]
    if not kept:
        raise Refused(f"{name} has expired. Start Offline APK on main from the Actions page, then this workflow again.")
    return kept[-1]


def find(repository, commit):
    current = github(f"repos/{repository}/commits/main")["sha"]
    if current != commit:
        raise Refused(f"main has moved from {commit[:7]} to {current[:7]}. Start this workflow again, do not re-run it.")
    runs = github(f"repos/{repository}/actions/workflows/offline-apk.yml/runs?head_sha={commit}&per_page=100")
    run = signed_run(runs["workflow_runs"], commit)
    artifacts = github(f"repos/{repository}/actions/runs/{run['id']}/artifacts?per_page=100")
    return {"run": run["id"], "name": signed_artifact(artifacts["artifacts"], commit)["name"]}


# check


def tool(name, *arguments):
    """What a program of the newest Android build tools prints."""
    folders = Path(os.environ["ANDROID_HOME"], "build-tools").iterdir()
    newest = max(folders, key=lambda folder: [int(number) for number in re.findall(r"\d+", folder.name)])
    result = subprocess.run([newest / name, *arguments], capture_output=True, text=True)
    if result.returncode != 0:
        raise Refused(f"{name} refuses the APK: {' '.join((result.stdout + result.stderr).split())}")
    return result.stdout


def badging(apk):
    """The package, version code and version name of the APK."""
    printed = tool("aapt2", "dump", "badging", str(apk))
    found = re.match(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", printed)
    if not found:
        raise Refused("aapt2 does not tell the version of the APK.")
    return found[1], int(found[2]), found[3]


def online_code():
    """The highest version code in the archive online, or None when there is no archive yet."""
    # The time keeps an older copy from being served.
    request = urllib.request.Request(f"{setting('repo_url')}/index-v2.json?{int(time.time())}")
    try:
        with urllib.request.urlopen(request, timeout=60) as answer:
            versions = json.load(answer)["packages"][package()]["versions"].values()
            return max(version["manifest"]["versionCode"] for version in versions)
    except urllib.error.HTTPError as error:
        if error.code == 404:
            return None
        failure = error
    except (OSError, ValueError, KeyError) as error:
        failure = error
    raise Refused(f"The archive cannot tell which version is online: {failure!r}. Try again later.")


def check(apk, commit):
    printed = tool("apksigner", "verify", "--print-certs", str(apk))
    certificates = set(re.findall(r"certificate SHA-256 digest: ([0-9a-f]{64})", printed))
    if certificates != {apk_certificate()}:
        raise Refused(f"The APK is signed by {sorted(certificates) or 'nobody'}, not the fork's key {apk_certificate()}.")
    name, code, version = badging(apk)
    if name != package():
        raise Refused(f"The APK is of the package {name}, not {package()}.")
    built = version.rpartition("-")[2]
    if len(built) < 7 or not commit.startswith(built):
        raise Refused(f"The APK is version {version}, not a build of the commit {commit[:7]}.")
    online = online_code()
    if online is not None and code <= online:
        raise Refused(f"The version code {code} is not above {online}, which is online already: no phone would update.")
    print(f"Online now: {online or 'no archive yet'}")
    return {"code": code, "version": version}


# build


def fdroid_update(work, environment):
    subprocess.run(["fdroid", "update"], cwd=work, env=environment, check=True)


def certificate_fingerprint(arguments, environment):
    """The SHA-256 of the first certificate that keytool prints."""
    result = subprocess.run(["keytool", *arguments, "-rfc"], env=environment, capture_output=True, text=True)
    pem = re.search(r"-----BEGIN CERTIFICATE-----(.+?)-----END CERTIFICATE-----", result.stdout, re.DOTALL)
    if result.returncode != 0 or not pem:
        raise Refused(
            "keytool cannot read the certificate of the index key. Check that FDROID_KEYSTORE_PASSWORD and "
            f"FDROID_KEY_ALIAS belong to the keystore: {result.stdout.strip()}"
        )
    return hashlib.sha256(base64.b64decode(pem[1])).hexdigest()


def _keystore(environment):
    missing = [name for name in SECRETS if not environment.get(name)]
    if missing:
        raise Refused(
            f"Secrets missing from the repository: {', '.join(missing)}. fork/ARCHIVIO-FDROID.md tells how to add them."
        )
    try:
        return base64.b64decode("".join(environment.pop("FDROID_KEYSTORE_BASE64").split()), validate=True)
    except binascii.Error:
        raise Refused("FDROID_KEYSTORE_BASE64 is not a base64 text.") from None


def _check_index(repo, apk, code):
    index = json.loads((repo / "index-v2.json").read_text(encoding="utf-8"))
    held = [
        (name, version["manifest"]["versionCode"], version["file"]["sha256"])
        for name, app in index["packages"].items()
        for version in app["versions"].values()
    ]
    expected = [(package(), code, hashlib.sha256(apk.read_bytes()).hexdigest())]
    if held != expected or index["repo"]["address"] != setting("repo_url"):
        raise Refused(f"The index is for {index['repo']['address']} and holds {held}, not {expected}.")


def build(apk, site, temporary):
    environment = dict(os.environ)
    keystore = _keystore(environment)
    _, code, _ = badging(apk)
    with tempfile.TemporaryDirectory(dir=temporary) as folder:
        work = Path(folder, "archive")
        shutil.copytree(SETTINGS, work)
        (work / "config.yml").chmod(0o600)
        repo = work / "repo"
        repo.mkdir()
        shutil.copyfile(apk, repo / f"{package()}_{code}.apk")

        key = Path(folder, "index-key.p12")
        environment["FDROID_KEYSTORE"] = str(key)
        try:
            key.touch(mode=0o600)
            key.write_bytes(keystore)
            alias = ("-alias", environment["FDROID_KEY_ALIAS"])
            password = ("-storepass:env", "FDROID_KEYSTORE_PASSWORD")
            fingerprint = certificate_fingerprint(["-exportcert", "-keystore", str(key), *alias, *password], environment)
            fdroid_update(work, environment)
        finally:
            key.unlink(missing_ok=True)

        _check_index(repo, apk, code)
        # What a phone reads, not what the key says.
        if certificate_fingerprint(["-printcert", "-jarfile", str(repo / "entry.jar")], environment) != fingerprint:
            raise Refused("The index is not signed with the key of the secrets.")
        shutil.copytree(repo, Path(site, "fdroid/repo"), ignore=shutil.ignore_patterns("status"))
    return {"fingerprint": fingerprint.upper()}


def main(arguments=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    commands = parser.add_subparsers(dest="command", required=True)
    finding = commands.add_parser("find")
    finding.add_argument("--repository", required=True, help="owner/name")
    checking = commands.add_parser("check")
    checking.add_argument("apk", type=Path)
    for command in (finding, checking):
        command.add_argument("--commit", required=True, help="the commit of main this workflow started from")
    building = commands.add_parser("build")
    building.add_argument("apk", type=Path)
    building.add_argument("--site", type=Path, required=True, help="the folder to make, for GitHub Pages")
    building.add_argument("--temporary", type=Path, help="where to work; the key is there while the index is signed")
    options = parser.parse_args(arguments)
    try:
        if options.command == "find":
            answers = find(options.repository, options.commit)
        elif options.command == "check":
            answers = check(options.apk, options.commit) | {"address": setting("repo_url")}
        else:
            answers = build(options.apk, options.site, options.temporary)
    except Refused as refusal:
        print(f"::error::{refusal}")
        return 1
    lines = "".join(f"{key}={value}\n" for key, value in answers.items())
    print(lines, end="")
    if "GITHUB_OUTPUT" in os.environ:
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
            output.write(lines)
    return 0


if __name__ == "__main__":
    sys.exit(main())
