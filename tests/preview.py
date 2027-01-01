"""Check the signed release candidate against the CI build without sharing a signing key."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
from zipfile import ZipFile

import quest_package

# Public certificate of the existing Preview installation.
CERT = "429472041518ce04b6198f4bac952fdf4356b99398ca35fad90b2d98635516ea"
DOWNLOADS = Path("downloads")
BUILD = Path("app/build/outputs/apk")
PHONE, TV, VR = "preview", "tvPreview", "vr"
PACKAGES = {
    PHONE: "local.torsher.touch",
    TV: "local.torsher.touch.tv",
    VR: quest_package.VR_PACKAGE,
}
PREFIXES = {PHONE: "Torsher-Touch", TV: "Torsher-Touch-TV", VR: "Touch-VR"}
SERVER_PART = r"(?:0|[1-9][0-9]{0,5})"
NUMBERED = re.compile(
    rf"({SERVER_PART}\.{SERVER_PART}\.{SERVER_PART})-((?!000)[0-9]{{3}})(?:-beta([1-9]|[1-8][0-9]|9[0-8]))?"
)
LAST_LEGACY_CODE = 101100099
FIRST_UNIFIED_RELEASE = ((1, 12, 0), 5)
LAST_STANDALONE_VR = {"versionName": "1.12.0-002", "versionCode": 2}
INSTALL_PERMISSION = "android.permission.REQUEST_INSTALL_PACKAGES"
V1_SIGNATURE_ENTRY = re.compile(r"META-INF/(?:MANIFEST\.MF|[A-Z0-9_-]{1,8}\.(?:SF|RSA|DSA|EC))")


def unified(version):
    numbered = NUMBERED.fullmatch(version)
    if not numbered:
        return False
    base, revision, _ = numbered.groups()
    return (tuple(map(int, base.split("."))), int(revision)) >= FIRST_UNIFIED_RELEASE


def release_filename(version, code, variant):
    prefix = PREFIXES[variant]
    if NUMBERED.fullmatch(version):
        minimum = 0 if variant == VR and not unified(version) else LAST_LEGACY_CODE
        if not minimum < code <= 2_100_000_000:
            raise ValueError("Unexpected Android versionCode")
        return f"{prefix}-{version}.apk"
    # Keep offline review of the signed 1.11.0 and preview archives working.
    if variant == VR or not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError("Unexpected APK version")
    major, minor, patch = map(int, version.split("."))
    number = code % 100
    expected = (major * 1000000 + minor * 1000 + patch) * 100 + number
    if not number or expected != code:
        raise ValueError("Unexpected APK version")
    suffix = "" if number == 99 else f"-preview{number}"
    return f"{prefix}-{version}{suffix}.apk"


def identity(badging, filename):
    """Audit the merged APK, including permissions added by dependencies."""
    header = re.match(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging)
    if not header:
        raise ValueError("Missing APK identity")
    package, raw_code, version = header.groups()
    code = int(raw_code)
    variant = next((name for name, value in PACKAGES.items() if value == package), None)
    if variant is None:
        raise ValueError("Unexpected package")
    if filename != release_filename(version, code, variant):
        raise ValueError("Unexpected APK version")
    if "application-debuggable" in badging:
        raise ValueError("Debuggable APK")
    permissions = set(re.findall(r"^uses-permission[^:\n]*: name='([^']+)'", badging, re.M))
    allowed = {"android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
               "android.permission.WAKE_LOCK", f"{package}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}
    required = {"android.permission.INTERNET"}
    if variant == VR:
        required.update(quest_package.VR_PERMISSIONS)
        if unified(version):
            required.add(INSTALL_PERMISSION)
        if not any(line.startswith(quest_package.PANEL) for line in badging.splitlines()):
            raise ValueError("Missing Quest panel launcher")
    elif code >= 101100112:
        required.add(INSTALL_PERMISSION)
    if variant == TV and code >= 101100113:
        required.add("com.android.providers.tv.permission.WRITE_EPG_DATA")
    if not required <= permissions or permissions - (allowed | required):
        raise ValueError(f"Review merged APK permissions: {sorted(permissions)}")
    # aapt2 uses minSdkVersion, whereas aapt calls the same field sdkVersion.
    sdk = dict(re.findall(r"^(sdkVersion|minSdkVersion|targetSdkVersion):'(\d+)'", badging, re.M))
    minimum = sdk.get("minSdkVersion") or sdk.get("sdkVersion")
    if not minimum or "targetSdkVersion" not in sdk:
        raise ValueError("Missing APK SDK level")
    return {"package": package, "versionName": version, "versionCode": code,
            "minSdk": int(minimum), "targetSdk": int(sdk["targetSdkVersion"]),
            "permissions": sorted(permissions)}


def android_tool(name):
    sdk = os.environ.get("ANDROID_HOME")
    return Path(sdk) / "build-tools/37.0.0" / name if sdk else Path(name)


def inspect_apk(apk, filename):
    aapt = android_tool("aapt2" if filename.startswith("Touch-VR-") else "aapt")
    return identity(subprocess.check_output([aapt, "dump", "badging", apk], text=True), filename)


def verify_certificate(apk, *options):
    certs = subprocess.check_output([android_tool("apksigner"), "verify", "--print-certs", *options, apk], text=True)
    # Build Tools 37 prefixes the digest with e.g. "V3.0 Signer:" or "V1 Signer:".
    # Older tools use "Signer #1". Count all reported digests to reject extra signers.
    signers = re.findall(r"certificate SHA-256 digest: ([0-9a-f]{64})$", certs, re.M)
    if signers != [CERT]:
        raise ValueError("APK certificate changed")


def verify_preview(apk, digest):
    if sha256(apk.read_bytes()).hexdigest() != digest:
        raise ValueError("APK SHA-256 mismatch")
    verify_certificate(apk)
    return {**inspect_apk(apk, apk.name), "filename": apk.name, "apkSHA256": digest,
            "previewCertificateSHA256": CERT}


def review(apk):
    entries = [line.split() for line in manifest()]
    matches = [digest for digest, name in entries if name == apk.name]
    if len(matches) != 1:
        raise ValueError("Need one exact filename in downloads/SHA256SUMS.txt")
    return verify_preview(apk, matches[0])


def payload(apk):
    """AGP adds checkout-specific VCS metadata. Compare all other entries after decompression."""
    with ZipFile(apk) as archive:
        entries = archive.infolist()
        if len(entries) != len(set(archive.namelist())):
            raise ValueError(f"Duplicate APK entries in {apk}")
        return {entry.filename: sha256(archive.read(entry)).digest() for entry in entries
                if entry.filename != "META-INF/version-control-info.textproto"}


def check_payload(build_apk, signed_apk, *, unsigned_vr=False):
    built, signed = payload(build_apk), payload(signed_apk)
    changed = sorted(name for name in built.keys() | signed.keys() if built.get(name) != signed.get(name))
    if not changed:
        return
    if unsigned_vr and all(name not in built and V1_SIGNATURE_ENTRY.fullmatch(name) for name in changed):
        # Verify the retained signer using API 23, which only supports v1 APK signatures.
        verify_certificate(signed_apk, "--min-sdk-version", "23", "--max-sdk-version", "23")
        return
    raise ValueError(f"Signed APK differs from the CI build in {len(changed)} entries: {changed[:5]}")


def built_apk(build, variant):
    build = build / variant
    metadata = json.loads((build / "output-metadata.json").read_text())
    element, = metadata["elements"]
    if metadata["applicationId"] != PACKAGES[variant]:
        raise ValueError("Unexpected applicationId")
    version, code = element["versionName"], element["versionCode"]
    filename = release_filename(version, code, variant)
    return build / element["outputFile"], filename, version, code


def release_builds(build):
    phone = built_apk(build, PHONE)
    _, _, version, _ = phone
    builds = [phone, built_apk(build, TV)]
    if unified(version):
        builds.append(built_apk(build, VR))
    return builds


def check_build_identity(details, version, code):
    if details["versionCode"] != code:
        raise ValueError("APK versionCode differs from Gradle metadata")
    if details["versionName"] != version:
        raise ValueError("APK versionName differs from Gradle metadata")


def check_apk_payload(apk, details):
    if details["package"] == PACKAGES[VR]:
        quest_package.verify_payload(apk, android_tool("zipalign"))


def audit_build(build):
    release = []
    for path, name, version, code in release_builds(build):
        details = inspect_apk(path, name)
        check_build_identity(details, version, code)
        check_apk_payload(path, details)
        release.append(details)
    check_release(release)


def candidate(build, entry):
    path, expected, version, code = build
    digest, filename = entry.split()
    if filename != expected:
        raise ValueError(f"Manifest entry does not match {expected}")
    apk = DOWNLOADS / filename
    details = verify_preview(apk, digest)
    check_build_identity(details, version, code)
    check_apk_payload(apk, details)
    check_payload(path, apk, unsigned_vr=path.name == "app-vr-unsigned.apk")
    return apk, details


def check_upgrade(previous, current):
    if current["versionCode"] <= previous["versionCode"]:
        raise ValueError("Android versionCode must increase")
    old = NUMBERED.fullmatch(previous["versionName"])
    new = NUMBERED.fullmatch(current["versionName"])
    if not new:
        raise ValueError("Expected a numbered Touch release")
    old_base, old_rev, old_beta = old.groups() if old else (previous["versionName"], "0", None)
    base, rev, beta = new.groups()
    if base != old_base or not old:
        if tuple(map(int, base.split("."))) < tuple(map(int, old_base.split("."))) or rev != "001":
            raise ValueError("The first Touch build for a server base must start at 001")
    elif int(rev) < int(old_rev) or (rev == old_rev and int(beta or 99) <= int(old_beta or 99)):
        raise ValueError("Touch release must increase")


def check_release(release):
    versions = {(item["versionName"], item["versionCode"]) for item in release}
    if len(versions) != 1:
        raise ValueError("All APKs must belong to the same release")


def check_history(release, history):
    if not NUMBERED.fullmatch(release[0]["versionName"]):
        return
    previous_count = 2
    if history and history[-1].split()[-1].startswith("Touch-VR-"):
        previous_count = 3
    if len(history) < previous_count or previous_count > len(release):
        raise ValueError("Previous signed release required")
    previous_release = []
    for item, entry in zip(release, history[-previous_count:]):
        digest, name = entry.split()
        if Path(name).name != name:
            raise ValueError("Unexpected previous filename")
        previous = verify_preview(DOWNLOADS / name, digest)
        if previous["package"] != item["package"]:
            raise ValueError("Previous package mismatch")
        check_upgrade(previous, item)
        previous_release.append(previous)
    check_release(previous_release)
    if previous_count == 2:
        if unified(previous_release[0]["versionName"]):
            raise ValueError("Previous signed VR APK required")
        if len(release) == 3:
            check_upgrade(LAST_STANDALONE_VR, release[2])


def manifest():
    return [line for line in (DOWNLOADS / "SHA256SUMS.txt").read_text().splitlines() if line.strip()]


def candidates(build=BUILD):
    entries = manifest()
    builds = release_builds(build)
    count = len(builds)
    if len(entries) < count:
        raise ValueError(f"Expected {count} release entries in downloads/SHA256SUMS.txt")
    verified = [candidate(output, entry) for output, entry in zip(builds, entries[-count:])]
    paths, release = zip(*verified)
    check_release(release)
    check_history(release, entries[:-count])
    return paths


def stage(build, directory, signed_vr=None):
    """Prepare signed release files in a separate directory."""
    entries = manifest()
    files = release_builds(build)
    if signed_vr and len(files) != 3:
        raise ValueError("--signed-vr requires a unified release")
    directory.mkdir(parents=True, exist_ok=False)
    release, sums = [], []
    for path, filename, version, code in files:
        source = signed_vr if signed_vr and filename.startswith("Touch-VR-") else path
        target = directory / filename
        shutil.copyfile(source, target)
        digest = sha256(target.read_bytes()).hexdigest()
        details = verify_preview(target, digest)
        check_build_identity(details, version, code)
        if not NUMBERED.fullmatch(details["versionName"]):
            raise ValueError("Expected a numbered Touch build matching Gradle metadata")
        check_apk_payload(target, details)
        if source != path:
            check_payload(path, target, unsigned_vr=path.name == "app-vr-unsigned.apk")
        release.append(details)
        sums.append(f"{digest}  {filename}\n")
    check_release(release)
    check_history(release, entries)
    (directory / "SHA256SUMS.txt").write_text("".join(sums))
    return [directory / item["filename"] for item in release]


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    parser.add_argument("--apk-root", type=Path, default=BUILD)
    mode.add_argument("--audit-build", action="store_true", help="Check merged APKs before release signing.")
    mode.add_argument("--stage", type=Path, help="Prepare signed release files in a new directory.")
    mode.add_argument("--review", type=Path, help="Print verified APK details offline.")
    parser.add_argument("--signed-vr", type=Path, help="Signed Quest APK for --stage with an unsigned Gradle build.")
    args = parser.parse_args()
    if args.signed_vr and not args.stage:
        parser.error("--signed-vr requires --stage")
    if args.audit_build:
        audit_build(args.apk_root)
    elif args.review:
        print(json.dumps(review(args.review), indent=2))
    elif args.stage:
        print(*stage(args.apk_root, args.stage, args.signed_vr), sep="\n")
    else:
        print(*candidates(args.apk_root), sep="\n")
