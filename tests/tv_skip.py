"""Verify automatic skipping against the TV storefront's existing skip actions."""
import html
import os
from pathlib import Path
import re
import subprocess
import tempfile


ROOT = Path(__file__).resolve().parents[1]
SCRIPT = (ROOT / 'app/src/tvPreview/assets/tv-skip.js').read_text()

FIXTURE = """
<!doctype html><html data-platform="tv"><head>
<meta charset="utf-8"><title>INCOMPLETE</title>
</head><body><div id="app">
  <main class="player">
    <video class="player__video"></video>
    <div class="osd"><button class="timeline">Timeline</button></div>
  </main>
</div>
<script>
location.hash = '/play/library/first';
const player = document.querySelector('.player');
const video = player.querySelector('video');
const osd = player.querySelector('.osd');
const timeline = osd.querySelector('.timeline');
let paused = false, seeking = false, position = 12, ready = 4;
Object.defineProperties(video, {
  paused: { get: () => paused },
  seeking: { get: () => seeking },
  currentTime: { get: () => position, set: () => { throw Error('Bypassed the skip action'); } },
  readyState: { get: () => ready },
});
const clicked = [];
function marker(label, inOsd = false) {
  const action = document.createElement('button');
  action.className = 'action-button ' + (inOsd ? 'player-skip-action' : 'player-skip');
  const caption = document.createElement('span');
  caption.className = 'action-button__label';
  caption.textContent = label;
  action.append(caption, Object.assign(document.createElement('span'), { textContent: label }));
  action.addEventListener('click', () => clicked.push(label));
  (inOsd ? osd : player).append(action);
  return action;
}
function media(event, time = position) {
  position = time;
  video.dispatchEvent(new Event(event));
}
</script>
"""

TEST = """
const errors = [];
const check = (ok, message) => { if (!ok) errors.push(message); };
const settle = () => new Promise(resolve => setTimeout(resolve, 20));
async function run() {
  let prompt = marker('Skip intro');
  await settle();
  check(!clicked.length, 'automatic skipping was enabled by default');
  ttSkipSegments(false, true);
  await settle();
  check(!clicked.length, 'credits opt-in also skipped the intro');
  ttSkipSegments(true, false);
  await settle();
  check(clicked.join() === 'Skip intro', 'did not use the English intro action');

  prompt.remove();
  prompt = marker('Skip intro', true);
  osd.classList.add('osd--visible');
  media('timeupdate', 13);
  await settle();
  check(clicked.length === 1, 'retried the same marker after switching to OSD');
  prompt.click();
  check(clicked.length === 2, 'manual fallback lost its click handler');

  prompt.remove();
  const fake = marker('Unknown intro label');
  media('timeupdate', 14);
  await settle();
  check(clicked.length === 2, 'used an unidentified marker');
  fake.remove();
  const labelOnly = document.createElement('button');
  labelOnly.textContent = 'Skip intro';
  labelOnly.addEventListener('click', () => clicked.push('unrelated'));
  player.append(labelOnly);
  media('timeupdate', 15);
  await settle();
  check(clicked.length === 2, 'looked up an unrelated button by text');
  labelOnly.remove();

  osd.classList.remove('osd--visible');
  prompt = marker('Пропустить заставку', true);
  await settle();
  check(clicked.length === 2, 'used a hidden OSD action');
  osd.classList.add('osd--visible');
  await settle();
  check(clicked.join('|') === 'Skip intro|Skip intro|Пропустить заставку', 'did not use the Russian OSD action');

  prompt.remove();
  prompt = marker('跳过片尾', true);
  await settle();
  check(clicked.length === 3, 'intro opt-in also skipped credits');
  paused = true;
  ttSkipSegments(true, true);
  await settle();
  check(clicked.length === 3, 'skipped while paused');
  paused = false;
  seeking = true;
  media('playing');
  await settle();
  check(clicked.length === 3, 'skipped during a seek');
  seeking = false;
  ready = 1;
  media('seeked');
  await settle();
  check(clicked.length === 3, 'skipped before current video data was ready');

  ready = 4;
  const panel = document.createElement('div');
  panel.className = 'panel';
  panel.textContent = 'Playback settings';
  player.append(panel);
  media('loadeddata');
  await settle();
  check(clicked.length === 3, 'skipped through a settings panel');
  panel.remove();
  timeline.classList.add('timeline--locked');
  await settle();
  check(clicked.length === 3, 'skipped with locked transport');
  timeline.classList.remove('timeline--locked');
  location.hash = '/play/library/room';
  await settle();
  check(clicked.length === 3, 'skipped in a Watch Together room');

  location.hash = '/play/library/second';
  prompt.disabled = true;
  await settle();
  check(clicked.length === 3, 'skipped with a disabled action');
  prompt.disabled = false;
  await settle();
  check(clicked.length === 4 && clicked[3] === '跳过片尾', 'did not use the Chinese credits action');
  location.hash = '/play/library/third';
  await settle();
  check(clicked.length === 5 && clicked[4] === '跳过片尾', 'player route change did not reset the opportunity');
  location.hash = '/';
  await settle();
  check(clicked.length === 5, 'skipped outside the player route');
}
run().catch(error => errors.push(String(error))).then(() => { document.title = JSON.stringify(errors); });
"""

with tempfile.TemporaryDirectory() as work:
    page = Path(work) / 'fixture.html'
    page.write_text(FIXTURE + f'<script>{SCRIPT}\n{SCRIPT}\n{TEST}</script></body></html>', encoding='utf-8')
    args = [
        os.environ['CHROME'], '--disable-dev-shm-usage', '--disable-gpu', '--disable-background-networking',
        '--host-resolver-rules=MAP * ~NOTFOUND', f'--user-data-dir={work}/profile',
        '--window-size=1280,720', '--virtual-time-budget=2000', '--dump-dom', page.as_uri(),
    ]
    dom = subprocess.check_output(args, stderr=subprocess.DEVNULL, timeout=15).decode()
    result = html.unescape(re.search(r'<title>(.*?)</title>', dom)[1])
    print(result, flush=True)
    if result != '[]':
        raise SystemExit(1)
