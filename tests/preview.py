"""Check the signed release candidate against the CI build without sharing a signing key."""
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import subprocess
from zipfile import ZipFile

# Public certificate of the existing Preview installation.
CERT = "429472041518ce04b6198f4bac952fdf4356b99398ca35fad90b2d98635516ea"
DOWNLOADS = Path("downloads")
BUILD = Path("app/build/outputs/apk/preview")


def payload(apk):
    """AGP adds checkout-specific VCS metadata. Compare all other entries after decompression."""
    with ZipFile(apk) as archive:
        entries = archive.infolist()
        if len(entries) != len(set(archive.namelist())):
            raise ValueError(f"Duplicate APK entries in {apk}")
        return {entry.filename: sha256(archive.read(entry)).digest() for entry in entries
                if entry.filename != "META-INF/version-control-info.textproto"}


def candidate():
    metadata = json.loads((BUILD / "output-metadata.json").read_text())
    element, = metadata["elements"]
    digest, filename = (DOWNLOADS / "SHA256SUMS.txt").read_text().splitlines()[-1].split()
    version = element["versionName"]
    number = element["versionCode"] % 100
    if filename != f"Torsher-Touch-{version}-preview{number}.apk":
        raise ValueError("Last manifest entry does not match the built Preview version")
    apk = DOWNLOADS / filename
    if sha256(apk.read_bytes()).hexdigest() != digest:
        raise ValueError("Preview SHA-256 mismatch")
    signer = Path(os.environ["ANDROID_HOME"]) / "build-tools/37.0.0/apksigner"
    certs = subprocess.check_output([signer, "verify", "--print-certs", apk], text=True)
    if set(re.findall(r"certificate SHA-256 digest: ([0-9a-f]{64})", certs)) != {CERT}:
        raise ValueError("Preview certificate changed")
    built = payload(BUILD / element["outputFile"])
    signed = payload(apk)
    changed = sorted(name for name in built.keys() | signed.keys() if built.get(name) != signed.get(name))
    if changed:
        raise ValueError(f"Signed APK differs from the CI build in {len(changed)} entries: {changed[:5]}")
    return apk


if __name__ == "__main__":
    print(candidate())
