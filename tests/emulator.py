"""Run only on the fresh, English Android 15 emulator in CI. No server or account is used."""
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from xml.etree import ElementTree

APP = "local.torsher.touch"
ACTIVITY = APP + "/app.torsher.androidtv.MainActivity"
REPORTS = Path("app/build/reports/emulator")


def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=30, text=True).strip()


def shell(*args):
    return adb("shell", *args)


def capture(name):
    with (REPORTS / f"{name}.png").open("wb") as stream:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=stream, timeout=15, check=True)


def form(*, landscape=False, error=False):
    for _ in range(8):
        if "dumped" not in shell("uiautomator", "dump", "/sdcard/window.xml").lower():
            continue
        xml = shell("cat", "/sdcard/window.xml")
        tree = ElementTree.fromstring(xml)
        nodes = [node for node in tree.iter("node") if node.get("package") == APP]
        field = next((node for node in nodes if node.get("class") == "android.widget.EditText"), None)
        texts = [node.get("text", "") for node in nodes]
        rotated = tree.get("rotation") in ("1", "3")
        if field is not None and rotated == landscape and "Connect" in texts:
            if not error or any("like 192.168.1.10" in text for text in texts):
                return field
        time.sleep(0.5)
    raise RuntimeError(f"Form not ready (landscape={landscape}, validation={error})")


def launch():
    shell("am", "start", "-W", "-n", ACTIVITY)


def check(apk):
    if os.environ.get("GITHUB_ACTIONS") != "true" or shell("getprop", "ro.kernel.qemu") != "1":
        raise RuntimeError("Run on a disposable GitHub Actions emulator only")
    if "package:" + APP in shell("pm", "list", "packages", APP).splitlines():
        raise RuntimeError("Expected a fresh AVD")
    REPORTS.mkdir(parents=True, exist_ok=True)
    adb("install", apk)
    shell("settings", "put", "system", "accelerometer_rotation", "0")
    shell("settings", "put", "system", "user_rotation", "0")
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    field = form()
    capture("phone")
    left, top, right, bottom = map(int, re.findall(r"\d+", field.attrib["bounds"]))
    shell("input", "tap", str((left + right) // 2), str((top + bottom) // 2))
    shell("input", "text", "bad%saddress")
    shell("input", "keyevent", "KEYCODE_ENTER")
    form(error=True)
    capture("validation")
    shell("input", "keyevent", "KEYCODE_HOME")
    launch()
    form()
    shell("settings", "put", "system", "user_rotation", "1")
    form(landscape=True)
    capture("phone-landscape")
    shell("wm", "size", "1600x2560")
    shell("wm", "density", "240")
    time.sleep(1)
    form(landscape=True)
    capture("tablet-landscape")
    shell("settings", "put", "system", "user_rotation", "0")
    form()
    capture("tablet-portrait")
    if APP in adb("logcat", "-d", "-b", "crash"):
        raise RuntimeError("App crash in emulator log")


if __name__ == "__main__":
    try:
        check(sys.argv[1])
    except Exception:
        if REPORTS.exists():
            capture("failure")
        raise
