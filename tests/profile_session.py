"""Profile changes and sign-out via a local substitute for the original server UI."""
from http.cookies import SimpleCookie
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import re
from threading import Thread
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

    def wait(label, *, scroll=False, forbidden=()):
        deadline = time.monotonic() + 25
        labels = {}
        while time.monotonic() < deadline:
            path = "/sdcard/window.xml"
            if "dumped" not in dump_window(path).lower():
                continue
            tree = ElementTree.fromstring(shell("cat", path))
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
        remote = f"tcp:{server.server_port}"
        adb("reverse", "--no-rebind", remote, remote)
        Thread(target=server.serve_forever, daemon=True).start()
        try:
            tap(field)
            if not quest:
                shell("input", "keyevent", "KEYCODE_MOVE_END", *(["KEYCODE_DEL"] * len("bad address")))
            shell("input", "text", f"127.0.0.1:{server.server_port}")
            shell("input", "keyevent", "KEYCODE_ENTER")
            wait("Movies")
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
