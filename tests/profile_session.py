"""Profile changes and sign-out via a local substitute for the original server UI."""
from http.cookies import SimpleCookie
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import re
from threading import Event, Thread
import time
from xml.etree import ElementTree


PAGE = """<!doctype html>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>body{background:#121217;color:white}button{margin:12px;padding:18px}</style>
<div id="app"></div>
<script>
const app = document.getElementById("app");
const current = decodeURIComponent(document.cookie.split('viewer=')[1] || 'Amber');
function choose(name) {
    document.cookie = 'viewer=' + encodeURIComponent(name) + '; path=/';
    document.getElementById("selected").textContent = "Selected " + name;
}
if (!window.torsherBridge) {
    app.innerHTML = '<h2 id="selected">Test viewer</h2>' +
      ['Amber','Blue','Signed out'].map(v => '<button>' + v + '</button>').join('');
    for (const button of app.querySelectorAll('button'))
        button.onclick = () => choose(button.textContent);
} else {
    if (current === 'Signed out') {
        location.replace('#/connect');
        app.innerHTML = '<h2>Pairing required</h2>';
    } else {
        app.innerHTML = '<main class="home"><nav class="rail"><i class="rail__avatar"></i>' +
          '<span class="rail__label"></span></nav></main>';
        document.querySelector('.rail__label').textContent = current;
        window.addEventListener("hashchange", () => {
            if (decodeURIComponent(location.hash) !== '#/title/tmdb:movie:19995/sources?touchStereo=1') return;
            app.innerHTML = '<main class="sources"><div class="sources__controls"><button class="chip">Quality</button></div>' +
                '<div class="sources__list"><button class="source" id="flat"><span class="source__name">Film 2D</span></button>' +
                '<button class="source" id="stereo"><span class="source__name">Film HSBS</span></button></div></main>';
            const check = () => {
                if (window.touchVrMatch === 'tmdb:movie:19995' &&
                    getComputedStyle(document.getElementById('flat')).display === 'none' &&
                    getComputedStyle(document.getElementById('stereo')).display !== 'none') {
                    fetch('/fixture/stereo-ready');
                } else if (document.querySelector('.sources')) setTimeout(check, 100);
            };
            check();
        });
    }
    window.torsherBridge.postMessage(JSON.stringify({type:'ready'}));
}
</script>"""


class Fixture(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        path = self.path.partition("?")[0]
        if path == "/":
            content_type, body = "text/html", PAGE
        elif path == "/fixture/stereo-ready":
            self.server.stereo_ready.set()
            content_type, body = "text/plain", "ok"
        else:
            cookie = SimpleCookie(self.headers.get("Cookie", ""))
            viewer = cookie["viewer"].value if "viewer" in cookie else "Amber"
            if viewer not in ("Amber", "Blue") and path != "/api/health":
                self.send_error(401)
                return
            data = {
                "/api/health": {"status": "ok"},
                "/api/profiles": {"selected": True, "currentId": viewer, "items": [{"id": viewer, "name": viewer}]},
                "/api/home": {"rows": []},
                "/api/catalog/discover": {"page": 1, "totalPages": 1, "items": [
                    {"id": "tmdb:movie:801", "kind": "movie", "title": "Clouds"},
                ]},
                "/api/titles/tmdb:movie:19995/sources": {"indexers": {"total": 1, "failed": []}, "candidates": [
                    {"title": "Skyline.1080p24fpsH264FullOU3D.mkv", "confidence": "high"},
                    {"title": "Skyline.SBS", "confidence": "low"},
                ]},
                "/api/titles/tmdb:movie:801/sources": {"indexers": {"total": 1, "failed": []}, "candidates": [
                    {"title": "Clouds.1080p24fpsH264FullSBS3D.mkv", "confidence": "high"},
                ]},
                "/api/catalog/titles/tmdb:movie:19995": {
                    "id": "tmdb:movie:19995", "kind": "movie", "title": "Skyline", "year": 2009,
                },
                "/api/library/home/videos": {"items": [
                    {"id": "coast", "name": "Coast VR180 SBS"},
                    {"id": "dunes", "name": "Dunes VR360"},
                ]},
            }
            if path not in data:
                self.send_error(404)
                return
            content_type, body = "application/json", json.dumps(data[path])
        payload = body.encode()
        self.send_response(200)
        self.send_header("Content-Type", content_type + "; charset=utf-8")
        self.send_header("Content-Length", str(len(payload)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(payload)


def exercise(app, adb, shell, dump_window, field, capture, *, quest=False):
    def tap(node):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
        shell("input", "tap", str((x1+x2)//2), str((y1+y2)//2))

    def wait(label, *, scroll=False, forbidden=(), rotation=None):
        deadline = time.monotonic() + 25
        labels = {}
        while time.monotonic() < deadline:
            path = "/sdcard/window.xml"
            if "dumped" not in dump_window(path).lower():
                continue
            tree = ElementTree.fromstring(shell("cat", path))
            if rotation is not None and tree.get("rotation") != rotation:
                continue
            labels = {node.get(key): node for node in tree.iter("node") if node.get("package") == app
                      for key in ("text", "content-desc") if node.get(key)}
            if label in labels:
                if set(labels).intersection(forbidden):
                    raise AssertionError("Previous viewer controls are visible")
                return labels[label]
            if scroll and "Profile" in labels:
                _, bottom, width, _ = map(int, re.findall(r"\d+", labels["Profile"].get("bounds")))
                shell("input", "swipe", str(width//2), str(bottom*4//5), str(width//2), str(bottom//4), "450")
            time.sleep(.2)
        raise AssertionError(f"Expected {label}, saw {list(labels)}")

    def change(viewer):
        tap(wait("Settings", scroll=True))
        wait("Theme")
        tap(wait("Original server interface", scroll=True))
        tap(wait(viewer))
        wait("Selected " + viewer)
        shell("input", "keyevent", "KEYCODE_BACK")

    with ThreadingHTTPServer(("127.0.0.1", 0), Fixture) as server:
        server.stereo_ready = Event()
        remote = f"tcp:{server.server_port}"
        adb("reverse", "--no-rebind", remote, remote)
        Thread(target=server.serve_forever, daemon=True).start()
        try:
            tap(field)
            # Let the IME finish resizing the window before sending key events.
            # A single adb text burst during resize can move the decimal point.
            wait("Server address")
            if not quest:
                shell("input", "keyevent", "KEYCODE_MOVE_END", *(["KEYCODE_DEL"] * len("bad address")))
            address = f"127.0.0.1:{server.server_port}"
            for character in address:
                shell("input", "text", character)
            wait(address)
            shell("input", "keyevent", "KEYCODE_ENTER")
            wait("Movies")
            if quest:
                tap(wait("3D & VR"))
                wait("Find 3D Sources")
                capture("quest-cinema", landscape=True)
                # The automatic search must pick high-confidence OU and ignore low-confidence SBS.
                wait("OU")
                capture("quest-badges", landscape=True)
                tap(wait("VR180"))
                wait("Coast VR180 SBS", forbidden=("Dunes VR360",))
                tap(wait("360°"))
                wait("Dunes VR360", forbidden=("Coast VR180 SBS",))
                tap(wait("3D Movies"))
                wait("OU")
                tap(wait("View 3D Sources"))
                if not server.stereo_ready.wait(15):
                    raise AssertionError("The Quest source preset did not isolate the stereo release")
                wait("Film HSBS", forbidden=("Film 2D",))
                capture("quest-sources", landscape=True)
                shell("input", "keyevent", "KEYCODE_BACK")
                wait("View 3D Sources")
                shell("wm", "user-rotation", "lock", "0")
                wait("View 3D Sources", rotation="0")
                wait("SBS", forbidden=("OU",))
            tap(wait("Profile"))
            wait("Amber")
            if quest:
                tap(wait("About", scroll=True))
                wait("Torsher Virtual Touch")
                tap(wait("Update app"))
                wait("Check for updates")
                capture("quest-update")
                return
            change("Blue")
            wait("Theme")
            shell("input", "keyevent", "KEYCODE_BACK")
            wait("Blue", forbidden=("Amber",))
            capture("profile-switched")
            change("Signed out")
            wait("Pairing required")
            tap(wait("Profile"))
            tap(wait("Connect device", forbidden=("Amber", "Blue", "Watched", "Viewer")))
            wait("Pairing required")
        finally:
            server.shutdown()
            adb("reverse", "--remove", remote)
