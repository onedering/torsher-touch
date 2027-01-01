"""Audit the Quest launcher, permissions, native libraries and attribution."""
from hashlib import sha256
import json
from pathlib import Path
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
VR_PACKAGE = "local.torsher.touch.vr"
VR_PERMISSIONS = {
    "com.oculus.permission.HAND_TRACKING",
    "org.khronos.openxr.permission.OPENXR",
    "org.khronos.openxr.permission.OPENXR_SYSTEM",
}
PANEL = "launchable-activity: name='app.torsher.androidtv.QuestPanelActivity'"


def verify_payload(apk: Path, zipalign: Path):
    subprocess.run([zipalign, "-c", "-P", "16", "4", apk], check=True, stdout=subprocess.DEVNULL)
    with zipfile.ZipFile(apk) as archive:
        notices = {
            "licenses/tucaVR-MIT.txt": "app/src/vr/assets/licenses/tucaVR-MIT.txt",
            "privacy.md": "PRIVACY.md",
            "privacy-en.md": "docs/privacy-en.md",
        }
        for bundled, source in notices.items():
            if archive.read("assets/" + bundled) != (ROOT / source).read_bytes():
                raise ValueError(f"Outdated notice: {source}")
        for abi in ("arm64-v8a", "x86_64"):
            for lib in ("torsher_vr", "openxr_loader"):
                name = f"lib/{abi}/lib{lib}.so"
                with archive.open(name) as native:
                    if native.read(4) != b"\x7fELF":
                        raise ValueError(f"Invalid native library: {name}")
        report = json.loads(archive.read("assets/licenses/artifacts.json"))
        if not any(item.get("artifactId") == "openxr_loader_for_android" for item in report):
            raise ValueError("Missing OpenXR license")


def verify(apk: Path):
    from preview import android_tool, verify_preview

    digest = sha256(apk.read_bytes()).hexdigest()
    details = verify_preview(apk, digest)
    if details["package"] != VR_PACKAGE:
        raise ValueError("Expected the Quest package")
    verify_payload(apk, android_tool("zipalign"))
    print(details["package"], details["versionName"], details["versionCode"], digest)


if __name__ == '__main__':
    verify(Path(sys.argv[1]))
