"""Run only on the fresh, English Android 15 emulator in CI. Uses only synthetic accounts on loopback."""
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import time
from xml.etree import ElementTree

from profile_session import exercise

QUEST = __name__ == "__main__" and "--quest" in sys.argv[2:]
APP = "local.torsher.touch.vr" if QUEST else "local.torsher.touch"
ACTIVITY = APP + "/app.torsher.androidtv." + ("QuestPanelActivity" if QUEST else "MainActivity")
REPORTS = Path("app/build/reports/emulator")


def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=30, text=True).strip()


def shell(*args):
    return adb("shell", *args)


def dump_window(path):
    # During WebView startup Android can terminate the UIAutomator process.
    # Retry only that read. Do not replay actions or accept a stale XML dump.
    try:
        return shell("uiautomator", "dump", path)
    except subprocess.CalledProcessError as error:
        if error.returncode != 137:
            raise
        print("UIAutomator exited 137. Retrying the screen dump once.", flush=True)
        time.sleep(1)
        return shell("uiautomator", "dump", path)


def restore_rotation(landscape):
    # AVD startup and density changes can both reset the user's rotation lock.
    # Do not override app orientation when the emulator already has the right lock.
    wanted = "1" if landscape else "0"
    if "lock " + wanted in shell("wm", "user-rotation"):
        return False
    shell("wm", "user-rotation", "lock", wanted)
    return True


def capture(name, *, landscape=False):
    # UIAutomator can report the new rotation before the compositor switches buffers.
    deadline = time.monotonic() + 6
    restored = False
    while True:
        png = subprocess.check_output(["adb", "exec-out", "screencap", "-p"], timeout=15)
        width, height = struct.unpack(">II", png[16:24])
        if name in ("failure", "tv-failure") or (width > height) == landscape or time.monotonic() >= deadline:
            break
        if not restored and restore_rotation(landscape):
            restored = True
            if not name.startswith("tv-"):
                form(landscape=landscape, error=name == "validation")
            deadline = time.monotonic() + 6
        time.sleep(0.3)
    (REPORTS / f"{name}.png").write_bytes(png)
    print(f"{name}: {width}x{height}", flush=True)
    if name != "failure" and (width > height) != landscape:
        raise RuntimeError(f"Unexpected screen orientation for {name}")


def wait_on_pixel_launcher(tree):
    # The system may post the launcher's first-boot ANR after Touch takes focus.
    # Never dismiss an error belonging to Touch or an arbitrary "Wait" prompt.
    system = [n for n in tree.iter("node") if n.get("package") == "android"]
    if not any(n.get("text", "").replace("’", "'") == "Pixel Launcher isn't responding" for n in system):
        return False
    for node in system:
        if node.get("text") == "Wait":
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
            shell("input", "tap", str((x1+x2)//2), str((y1+y2)//2))
            return True
    return False


def wait_for_launcher():
    # AVD boot completion can precede Pixel Launcher initialization by several
    # seconds. Require its home screen to be interactive before launching Touch.
    shell("am", "start", "-W", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME")
    waited = False
    deadline = time.monotonic() + 55
    while time.monotonic() < deadline:
        if "dumped" not in dump_window("/sdcard/launcher.xml").lower():
            time.sleep(1)
            continue
        tree = ElementTree.fromstring(shell("cat", "/sdcard/launcher.xml"))
        if not waited and wait_on_pixel_launcher(tree):
            waited = True
            time.sleep(1)
            continue
        if any(node.get("package") in ("com.google.android.apps.nexuslauncher", "com.android.launcher3")
               and node.get("enabled") == "true" for node in tree.iter("node")):
            return
        time.sleep(1)
    raise RuntimeError("Android launcher did not finish starting")


def form(*, landscape=False, error=False):
    tree, field, texts = ElementTree.Element("empty"), None, []
    waited_for_launcher = False
    for _ in range(8):
        if "dumped" not in dump_window("/sdcard/window.xml").lower():
            continue
        xml = shell("cat", "/sdcard/window.xml")
        tree = ElementTree.fromstring(xml)
        # A density or display-size change also restarts Pixel Launcher. Wait
        # once for that specific system dialog, then require the actual form.
        if not waited_for_launcher and wait_on_pixel_launcher(tree):
            waited_for_launcher = True
            time.sleep(1)
            continue
        nodes = [node for node in tree.iter("node") if node.get("package") == APP]
        field = next((node for node in nodes if node.get("class") == "android.widget.EditText"), None)
        texts = [node.get("text", "") for node in nodes]
        rotated = tree.get("rotation") in ("1", "3")
        if field is not None and rotated == landscape and "Connect" in texts:
            if not error or any("like 192.168.1.10" in text for text in texts):
                return field
        if rotated != landscape:
            restore_rotation(landscape)
        time.sleep(0.5)
    print("Display rotation:", tree.get("rotation"), "field:", field is not None, "labels:", texts)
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
    shell("wm", "user-rotation", "lock", "0")
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    wait_for_launcher()
    launch()
    form()
    if QUEST:
        # Test Horizon's flat panel and the private updater with a synthetic
        # account. The Android emulator does not implement OpenXR.
        capture("panel")
        try:
            shell("wm", "size", "1050x1680")
            shell("wm", "user-rotation", "lock", "1")
            form(landscape=True)
            capture("panel-wide", landscape=True)
        finally:
            shell("wm", "size", "reset")
            # Use the short landscape viewport to check the source controls above the fold.
            shell("wm", "user-rotation", "lock", "1")
        exercise(APP, adb, shell, dump_window, form(landscape=True), capture, quest=True)
        if APP in adb("logcat", "-d", "-b", "crash"):
            raise RuntimeError("Quest panel crash in emulator log")
        shell("am", "force-stop", APP)
        return
    capture("phone")
    # Check rotation before opening the IME so it cannot cover the form.
    shell("wm", "user-rotation", "lock", "1")
    form(landscape=True)
    capture("phone-landscape", landscape=True)
    shell("wm", "size", "1600x2560")
    shell("wm", "density", "240")
    time.sleep(1)
    # A display reconfiguration can clear the phone's user rotation lock.
    shell("wm", "user-rotation", "lock", "1")
    form(landscape=True)
    capture("tablet-landscape", landscape=True)
    shell("wm", "user-rotation", "lock", "0")
    form()
    # The AVD sometimes restores landscape after the tablet density change.
    # Reassert the requested rotation, and still check both the form and PNG.
    if restore_rotation(False):
        form()
    capture("tablet-portrait")
    shell("wm", "size", "reset")
    shell("wm", "density", "reset")
    time.sleep(1)
    field = form()
    left, top, right, bottom = map(int, re.findall(r"\d+", field.attrib["bounds"]))
    shell("input", "tap", str((left + right) // 2), str((top + bottom) // 2))
    shell("input", "text", "bad%saddress")
    shell("input", "keyevent", "KEYCODE_ENTER")
    form(error=True)
    capture("validation")
    shell("input", "keyevent", "KEYCODE_HOME")
    launch()
    exercise(APP, adb, shell, dump_window, form(), capture)
    if APP in adb("logcat", "-d", "-b", "crash"):
        raise RuntimeError("App crash in emulator log")
    # Release both WebViews before the separate player and TV scenarios.
    shell("am", "force-stop", APP)


if __name__ == "__main__":
    try:
        check(sys.argv[1])
    except Exception:
        if REPORTS.exists():
            capture("failure")
        raise
