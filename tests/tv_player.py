"""Verify the TV transport against the storefront's OSD and remote-key contract."""
import html
import os
from pathlib import Path
import re
import subprocess
import tempfile
from web_labels import localize


ROOT = Path(__file__).resolve().parents[1]
SCRIPT = (ROOT / 'app/src/tvPreview/assets/tv-player.js').read_text()

FIXTURE = """
<!doctype html><html data-platform="tv" data-input="remote"><head>
<meta charset="utf-8"><title>INCOMPLETE</title>
<style>
  :root { --u: .75px; --color-accent: #ffd36b; --color-accent-ink: #17120a; }
  * { box-sizing: border-box; }
  body { margin: 0; }
  :focus, #outside { outline: 2px solid gold; }
  .player, .osd { position: absolute; inset: 0; }
  .osd { opacity: 0; pointer-events: none; }
  .osd--visible { opacity: 1; pointer-events: auto; }
  .osd__top { position: absolute; top: 5%; left: 8%; right: 8%; height: 10%; }
  .osd__bottom { position: absolute; bottom: 6%; left: 5%; right: 5%; height: 18%; }
  .timeline { width: 100%; }
</style></head>
<body><div id="app">
  <button id="outside">Catalog</button>
  <main class="player">
    <video class="player__video"></video>
    <div class="osd">
      <header class="osd__top">Episode and status</header>
      <div class="osd__bottom">
        <div data-focus-section="player-timeline"><button class="timeline" data-focusable>Time</button></div>
        <div data-focus-section="player-buttons"><button id="settings" data-focusable>Settings</button></div>
      </div>
    </div>
    <div data-focus-section="player-back"><button id="back" data-focusable>Back</button></div>
  </main>
</div>
"""

SERVER = """
const player = document.querySelector('.player');
const osd = player.querySelector('.osd');
const video = player.querySelector('video');
const timeline = osd.querySelector('.timeline');
const settings = osd.querySelector('#settings');
const back = player.querySelector('#back');
const outside = document.querySelector('#outside');
let current = timeline, panel, pressed, paused = false, position = 60, resets = 0, exits = 0, blankClicks = 0;
const media = [], entered = [];
Object.defineProperty(video, 'paused', { get: () => paused });
function toggle() {
  paused = !paused;
  video.dispatchEvent(new Event(paused ? 'pause' : 'play'));
}
function activate(el) {
  current = el;
  el.focus();
}
function show() {
  if (osd.classList.contains('osd--visible')) return;
  osd.classList.add('osd--visible');
  // Match PlayerPage's deferred focus assignment.
  Promise.resolve().then(() => activate(timeline));
}
function open() {
  panel = document.createElement('div');
  panel.className = 'panel';
  panel.innerHTML = '<button>Playback settings</button>';
  player.append(panel);
  activate(panel.querySelector('button'));
}
settings.addEventListener('click', open);
timeline.addEventListener('click', toggle);
// DOM changes may synthesize a stationary cursor event in headless Chrome.
player.addEventListener('mousemove', event => {
  if (!event.isTrusted || event.movementX || event.movementY) { resets++; show(); }
});
player.addEventListener('click', event => {
  if (!event.target.closest('[data-focusable]')) blankClicks++;
});
window.addEventListener('keydown', event => {
  const code = event.keyCode;
  if (code === 166) {
    if (panel) {
      panel.remove();
      panel = null;
      activate(settings);
    } else if (osd.classList.contains('osd--visible')) {
      osd.classList.remove('osd--visible');
    } else {
      exits++;
    }
    return;
  }
  if (panel) return;
  if ([227, 179, 228].includes(code)) {
    event.preventDefault();
    media.push(code);
    if (code === 179) toggle();
    else position += code === 227 ? -10 : 10;
    show();
  }
  const visible = osd.classList.contains('osd--visible');
  if (code === 13 && !visible) toggle();
  if (code === 13 && visible && !event.repeat) pressed = current;
  if ([37, 38, 39, 40].includes(code)) {
    if (!visible) show();
    else if (code === 38 && current === timeline) activate(back);
    else if (code === 38 && current === settings) activate(timeline);
    else if (code === 40 && current === back) activate(timeline);
    else if (code === 40 && current === timeline) activate(settings);
    else if (current === timeline && [37, 39].includes(code)) position += code === 37 ? -10 : 10;
  }
});
window.addEventListener('keyup', event => {
  if (event.keyCode !== 13) return;
  if (pressed) {
    entered.push(pressed.id || pressed.className);
    pressed.click();
  }
  pressed = null;
});
"""

TEST = """
const errors = [];
const check = (ok, message) => { if (!ok) errors.push(message); };
const settle = () => new Promise(resolve => setTimeout(resolve, 0));
function key(code, { type = 'keydown', repeat = false, from = document.activeElement } = {}) {
  const event = new KeyboardEvent(type, { bubbles: true, cancelable: true, repeat });
  Object.defineProperty(event, 'keyCode', { value: code });
  from.dispatchEvent(event);
  return event;
}
function press(code) {
  key(code);
  key(code, { type: 'keyup' });
}
async function run() {
  const group = osd.querySelector('.tt-tv-transport');
  const buttons = Array.from(group.querySelectorAll('button'));
  const [rewind, toggleButton, forward] = buttons;
  check(osd.querySelectorAll('.tt-tv-transport').length === 1, 'duplicate injection');
  check(group.getAttribute('aria-hidden') === 'true', 'hidden OSD was accessible');
  for (const surface of [player, video, osd]) {
    surface.tabIndex = -1;
    surface.focus();
    check(document.activeElement === surface, 'fixture surface not focused');
    check(getComputedStyle(surface).outlineStyle === 'none', 'focused video frame has outline');
  }
  rewind.click();
  check(media.length === 0, 'hidden OSD accepted a click');
  outside.focus();
  check(document.activeElement === outside, 'catalog did not regain focus');
  check(getComputedStyle(outside).outlineStyle !== 'none', 'catalog focus lost');
  const outsideEnter = key(13, { type: 'keyup' });
  check(!outsideEnter.defaultPrevented, 'transport swallowed an unrelated release');

  press(40);
  await settle();
  check(document.activeElement === toggleButton, 'first OSD did not focus center');
  check(group.getAttribute('aria-hidden') === 'false', 'visible OSD stayed inaccessible');
  check(toggleButton.getAttribute('aria-label') === 'Pause', 'playing state');
  const rects = buttons.map(button => button.getBoundingClientRect());
  const center = r => r.x + r.width / 2;
  check(Math.abs(center(rects[1]) - innerWidth / 2) < 1, 'OSD not centered horizontally');
  check(rects.every(r => r.width === r.height && r.height >= 48 &&
    Math.abs(r.y + r.height / 2 - innerHeight / 2) < 1), 'OSD not round and centered vertically');
  check(Math.abs(center(rects[1]) - center(rects[0]) - center(rects[2]) + center(rects[1])) < 1, 'OSD spacing');
  check(rects.every(r => r.top > osd.querySelector('.osd__top').getBoundingClientRect().bottom &&
    r.bottom < osd.querySelector('.osd__bottom').getBoundingClientRect().top), 'OSD overlapped existing controls');

  const down = key(13);
  key(13, { repeat: true });
  const up = key(13, { type: 'keyup' });
  check(down.defaultPrevented && up.defaultPrevented && media.join(',') === '179' && !entered.length,
    'long OK activated more than once or reached the server OK handler');
  check(paused && toggleButton.getAttribute('aria-label') === 'Play', 'pause state and label');
  press(37);
  check(document.activeElement === rewind && resets > 0, 'Left did not move focus or refresh OSD');
  press(37);
  check(document.activeElement === rewind && position === 60, 'Left at edge moved playback');
  press(13);
  check(position === 50 && media[1] === 227, 'rewind action');
  press(39);
  press(39);
  check(document.activeElement === forward, 'Right did not reach forward');
  press(13);
  check(position === 60 && media[2] === 228, 'forward action');

  const r = rects[1];
  const pointer = document.elementFromPoint(center(r), r.y + r.height / 2);
  check(toggleButton.contains(pointer), 'pointer could not reach Play');
  pointer.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true, detail: 1 }));
  pointer.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, detail: 1 }));
  check(!paused && media[3] === 179 && !blankClicks && document.activeElement === forward,
    'pointer activation leaked to the player or moved remote focus');

  press(40);
  check(document.activeElement === timeline, 'Down did not return to timeline');
  press(37);
  check(position === 50, 'timeline lost its original seek behavior');
  press(38);
  check(document.activeElement === toggleButton, 'Up from timeline did not return to center');
  press(38);
  check(document.activeElement === back, 'Back is unreachable from center');
  press(40);
  press(40);
  check(document.activeElement === settings, 'settings unreachable from center');
  press(13);
  await settle();
  check(group.hidden && document.activeElement === panel.querySelector('button'), 'panel lost focus or left transport exposed');
  const count = media.length;
  forward.click();
  check(media.length === count, 'transport accepted a click through the panel');
  press(166);
  await settle();
  check(!panel && !group.hidden && document.activeElement === settings, 'closing panel stole native focus');

  press(166);
  await settle();
  check(!osd.classList.contains('osd--visible') && group.getAttribute('aria-hidden') === 'true' &&
    !group.contains(document.activeElement), 'Back did not hide transport');
  press(166);
  check(exits === 1, 'second Back did not reach the server');
  press(40);
  await settle();
  check(document.activeElement === toggleButton, 'OSD reopen did not restore center focus');
  timeline.replaceWith(Object.assign(document.createElement('div'), { className: 'timeline timeline--locked' }));
  await settle();
  check(!osd.querySelector('.tt-tv-transport'), 'room guest got unauthorised controls');
  const replacement = osd.cloneNode(true);
  replacement.classList.remove('osd--visible');
  replacement.querySelector('.timeline').replaceWith(timeline);
  osd.replaceWith(replacement);
  await settle();
  check(replacement.querySelectorAll('.tt-tv-transport').length === 1, 'new OSD did not receive controls');
  player.remove();
  await settle();
  check(!document.querySelector('.tt-tv-transport'), 'left controls after exiting playback');
}
run().catch(error => errors.push(String(error))).then(() => { document.title = JSON.stringify(errors); });
"""

with tempfile.TemporaryDirectory() as work:
    page = Path(work) / 'fixture.html'
    script = localize(SCRIPT, "en")
    page.write_text(FIXTURE + f'<script>{SERVER}\n{script}\n{script}\n{TEST}</script></body></html>')
    for width, height in [(960, 540), (1280, 720), (1920, 1080)]:
        args = [
            os.environ['CHROME'], '--disable-dev-shm-usage', '--disable-gpu', '--disable-background-networking',
            '--host-resolver-rules=MAP * ~NOTFOUND', f'--user-data-dir={work}/profile',
            f'--window-size={width},{height}', '--virtual-time-budget=1000', '--dump-dom', page.as_uri(),
        ]
        dom = subprocess.check_output(args, stderr=subprocess.DEVNULL, timeout=15).decode()
        result = html.unescape(re.search(r'<title>(.*?)</title>', dom)[1])
        print(width, height, result, flush=True)
        if result != '[]':
            raise SystemExit(1)
