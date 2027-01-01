"""Smoke-test Touch TV on the disposable English Android CI emulator."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
import re
import sys
from threading import Thread
import time
from xml.etree import ElementTree

from emulator import REPORTS, adb, capture, dump_window, restore_rotation, shell

APP = "local.torsher.touch.tv"
ACTIVITY = APP + "/app.torsher.androidtv.TouchTvActivity"
SHOWCASE = "Original server showcase"
PANEL = "Torsher Touch TV"
PAGE = f"""<!doctype html>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>body {{ background: #19344a; color: white; text-align: center; font: 28px sans-serif; }}</style>
<div id="app"><main class="home"><h2></h2>
<nav class="rail rail--open"><div class="rail__items" data-focus-section="rail-home">
<button class="rail__item rail__item--current" data-focusable>Home</button>
<button class="rail__item" data-focusable>Movies</button>
</div></nav></main></div>
<script>
  torsherBridge.postMessage(JSON.stringify({{type: "ready"}}));
  // Give the native Ready handler time to react before exposing the test label.
  setTimeout(() => {{
    document.querySelector('h2').textContent = '{SHOWCASE}';
    document.querySelector('button').focus();
  }}, 500);
</script>
""".encode()


class Fixture(BaseHTTPRequestHandler):
    web_requests = 0

    def do_GET(self):
        if self.path == "/api/health":
            content_type, body = "application/json", b'{"status":"ok"}'
        elif self.path == "/?platform=tv":
            Fixture.web_requests += 1
            content_type, body = "text/html; charset=utf-8", PAGE
        elif self.path.startswith("/api/profiles"):
            content_type, body = "application/json", b'{"selected":true,"currentId":"test","items":[{"id":"test","name":"Morgan","language":"en-US"}]}'
        elif self.path.startswith("/api/home?"):
            content_type, body = "application/json", b'{"rows":[{"kind":"continue","title":"home.continue","items":[{"id":"entry","titleId":"resume","title":"My episode","duration":2400,"position":840,"season":1,"episode":2,"mediaFileId":"local-episode"}]}]}'
        elif self.path.startswith("/api/mine/v1/watched"):
            content_type, body = "application/json", b'{"total":1,"items":[{"kind":"movie","titleId":"seed","metadata":{"genres":["Drama"]}}]}'
        elif self.path.startswith("/api/mine/v1/recommendations"):
            content_type = "application/json"
            body = json.dumps({"items": [
                {"card": {"id": f"movie{i}", "kind": "movie", "title": f"Movie {i}"},
                 "genres": [{"name": "Drama"}]} for i in range(1, 17)
            ]}).encode()
        elif self.path.startswith("/api/catalog/titles/"):
            name = self.path.split("/")[-1].split("?")[0]
            content_type = "application/json"
            body = json.dumps({"id": name, "kind": "movie", "title": "Title details",
                               "year": 2026, "overview": "An evening at the cinema."}).encode()
        elif self.path.startswith(("/api/catalog/discover", "/api/mine/v1/diary")):
            content_type, body = "application/json", b'{"items":[],"entries":[]}'
        else:
            self.send_error(404)
            return
        self.send_response(200)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


def focused_labels(nodes):
    # A selected Compose Role.Tab may not expose ACTION_CLICK. Check actual
    # input focus for tabs and rows. The visible label may be on a child.
    return {
        label
        for row in nodes
        if row.get("focused") == "true" and row.get("focusable") == "true"
        for child in row.iter("node")
        for label in (child.get("text"), child.get("content-desc"))
        if label
    }


def wait_for_view(*expected, hidden=None, focus=None):
    deadline = time.monotonic() + 25
    labels, focused = set(), set()
    rotation = None
    while time.monotonic() < deadline:
        path = "/sdcard/touch-tv-window.xml"
        if "dumped" not in dump_window(path).lower():
            continue
        tree = ElementTree.fromstring(shell("cat", path))
        nodes = [node for node in tree.iter("node") if node.get("package") == APP]
        labels = {node.get(key) for node in nodes for key in ("text", "content-desc")} - {None, ""}
        focused = focused_labels(nodes)
        rotation = tree.get("rotation")
        if rotation not in ("1", "3"):
            # A density change can reset the AVD rotation lock after starting the TV app.
            # Only repair the initial setup. Subsequent screens must stay landscape.
            if expected == ("Connect",) and "Connect" in labels:
                restore_rotation(True)
        elif labels.issuperset(expected) and hidden not in labels and (focus is None or focused == {focus}):
            return nodes
        time.sleep(0.25)
    raise RuntimeError(f"Expected {expected}, hidden={hidden}, focus={focus}; saw {labels}, focus={focused}, rotation={rotation}")


def exercise(port):
    shell("am", "start", "-W", "-n", ACTIVITY)
    nodes = wait_for_view("Connect")
    field = next(node for node in nodes if node.get("class") == "android.widget.EditText")
    left, top, right, bottom = map(int, re.findall(r"\d+", field.attrib["bounds"]))
    shell("input", "tap", str((left + right) // 2), str((top + bottom) // 2))
    shell("input", "text", f"127.0.0.1:{port}")
    shell("input", "keyevent", "KEYCODE_ENTER")

    wait_for_view("Home", "Continue watching", "For you", "My episode", hidden=SHOWCASE, focus="My episode")
    capture("tv-startup", landscape=True)
    shell("input", "keyevent", "KEYCODE_DPAD_DOWN")
    wait_for_view("For you", "Movie 2", focus="Movie 2")
    shell("input", "keyevent", "KEYCODE_DPAD_RIGHT", "KEYCODE_DPAD_CENTER")
    wait_for_view("Title details", hidden=SHOWCASE, focus="Watch")
    capture("tv-title", landscape=True)
    shell("input", "keyevent", "KEYCODE_BACK")
    wait_for_view("For you", "Movie 4", focus="Movie 4")
    shell("input", "keyevent", "KEYCODE_MENU")
    wait_for_view(PANEL, focus="What to watch")
    shell("input", "keyevent", "KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_CENTER")
    wait_for_view("Player", "My episode", hidden=SHOWCASE, focus="Player")
    capture("tv-resume", landscape=True)
    shell("input", "keyevent", "KEYCODE_DPAD_DOWN")
    wait_for_view("Player", "My episode", hidden=SHOWCASE, focus="My episode")
    shell("input", "keyevent", "KEYCODE_BACK")
    wait_for_view("For you", "Home", hidden=PANEL, focus="Movie 4")
    shell("input", "keyevent", "KEYCODE_MENU")
    panel_nodes = wait_for_view(PANEL, "HyperHDR", focus="What to watch")
    capture("tv-panel", landscape=True)
    shell("input", "keyevent", "KEYCODE_DPAD_DOWN")
    wait_for_view(PANEL, focus="Home")

    account_switch = any(node.get("text") == "Switch account" for node in panel_nodes)
    shell("input", "keyevent", *(["KEYCODE_DPAD_DOWN"] * (4 + account_switch)))
    wait_for_view(PANEL, focus="HyperHDR")
    shell("input", "keyevent", "KEYCODE_DPAD_DOWN")
    wait_for_view(PANEL, focus="Update app")
    shell("input", "keyevent", "KEYCODE_DPAD_CENTER")
    wait_for_view("Update app", "Check for updates", focus="Check for updates")
    capture("tv-update", landscape=True)
    shell("input", "keyevent", "KEYCODE_BACK")
    wait_for_view(PANEL, hidden="Check for updates", focus="Update app")

    shell("input", "keyevent", "KEYCODE_DPAD_DOWN")
    wait_for_view(PANEL, focus="TV home & playback")
    shell("input", "keyevent", "KEYCODE_DPAD_CENTER")
    wait_for_view("Continue watching on TV", "Touch TV recommendations")
    capture("tv-home-options", landscape=True)
    shell("input", "keyevent", "KEYCODE_BACK")
    wait_for_view(PANEL, focus="What to watch")
    shell("input", "keyevent", *(["KEYCODE_DPAD_DOWN"] * (5 + account_switch)))
    wait_for_view(PANEL, focus="HyperHDR")
    shell("input", "keyevent", "KEYCODE_DPAD_CENTER")
    wait_for_view("HyperHDR", "Low-power mode")
    shell("input", "keyevent", "KEYCODE_BACK")
    wait_for_view(PANEL, hidden="Low-power mode", focus="HyperHDR")

    shell("input", "keyevent", "KEYCODE_BACK")
    wait_for_view("Home", "For you", hidden=PANEL)
    capture("tv-return", landscape=True)

    if Fixture.web_requests:
        raise AssertionError("Native navigation requested the server storefront")
    # Compatibility mode remains accessible on demand, and can return to native Home.
    shell("input", "keyevent", "KEYCODE_MENU")
    wait_for_view(PANEL, focus="What to watch")
    shell("input", "keyevent", *(["KEYCODE_DPAD_DOWN"] * 3), "KEYCODE_DPAD_CENTER")
    wait_for_view(SHOWCASE, hidden=PANEL)
    if Fixture.web_requests != 1:
        raise AssertionError("Compatibility mode must open one server document")
    shell("input", "keyevent", "KEYCODE_MENU")
    wait_for_view(PANEL, focus="What to watch")
    shell("input", "keyevent", "KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_CENTER")
    wait_for_view("Home", "For you", hidden=SHOWCASE)


def check(apk):
    if os.environ.get("GITHUB_ACTIONS") != "true" or shell("getprop", "ro.kernel.qemu") != "1":
        raise RuntimeError("Run on a disposable GitHub Actions emulator only")
    if "package:" + APP in shell("pm", "list", "packages", APP).splitlines():
        raise RuntimeError("Expected a fresh Touch TV install")
    REPORTS.mkdir(parents=True, exist_ok=True)
    with ThreadingHTTPServer(("127.0.0.1", 0), Fixture) as server:
        port = server.server_port
        remote = f"tcp:{port}"
        adb("reverse", "--no-rebind", remote, remote)
        worker = Thread(target=server.serve_forever, daemon=True)
        worker.start()
        try:
            adb("install", apk)
            shell("wm", "size", "1080x1920")
            shell("wm", "density", "320")
            shell("wm", "user-rotation", "lock", "1")
            shell("input", "keyevent", "KEYCODE_WAKEUP")
            shell("wm", "dismiss-keyguard")
            exercise(port)
            if APP in adb("logcat", "-d", "-b", "crash"):
                raise RuntimeError("Touch TV crash in emulator log")
        except Exception:
            try:
                capture("tv-failure", landscape=True)
            except Exception as error:
                print(f"Touch TV diagnostic screenshot: {error}", file=sys.stderr)
            raise
        finally:
            server.shutdown()
            adb("reverse", "--remove", remote)


if __name__ == "__main__":
    check(sys.argv[1])
