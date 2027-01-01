"""Exercise the Quest source preset against a stock-picker DOM in headless Chrome."""
import html
import os
from pathlib import Path
import re
import subprocess
import tempfile

from web_labels import localize


ROOT = Path(__file__).resolve().parents[1]
SCRIPT = (ROOT / 'app/src/vr/assets/vr-sources.js').read_text()

FIXTURE = """
<!doctype html>
<meta charset="UTF-8">
<title>Pending</title>
<style>.source, .sources__addon { display: flex }</style>
<div id="app">
  <button class="source" id="outside">Outside the picker</button>
  <section class="sources">
    <div class="sources__controls" data-focus-section="title-controls"><button class="chip">Quality</button></div>
    <div class="sources__list"><button class="library-row">Library</button></div>
  </section>
</div>
<script>
const app = document.getElementById('app');
const registered = new Set();
const directive = {
  mounted: button => registered.add(button),
  beforeUnmount: button => registered.delete(button),
};
app.__vue_app__ = { directive: name => name === 'focusable' ? directive : undefined };
function row(list, name, addon = false) {
  const button = document.createElement('button');
  const label = document.createElement('span');
  button.className = addon ? 'sources__addon' : 'source';
  label.className = addon ? 'sources__addon-name' : 'source__name';
  label.textContent = name;
  button.append(label);
  list.append(button);
  return button;
}
</script>
"""

CHECKS = """
const verify = (ok, message) => { if (!ok) throw Error(message); };
const visible = el => getComputedStyle(el).display !== 'none';
const tick = () => new Promise(resolve => setTimeout(resolve, 0));
(async () => {
  const first = app.querySelector('.sources');
  const list = first.querySelector('.sources__list');
  const chip = first.querySelector('.tt-vr-stereo');
  const status = first.querySelector('[role="status"]');
  verify(first.querySelectorAll('.tt-vr-stereo').length === 1 && registered.has(chip), 'register exactly once');
  verify(chip.getAttribute('aria-pressed') === 'false' && !!chip.getAttribute('aria-label'), 'accessible default');

  const stereo = [
    'Film.1080p.SBS.BluRay', 'Film.3D.H-SBS', 'Feature.side-by-side.1080p',
    'Film.OU.1080p', 'Film [ou] BluRay', 'Film.720p.ou', 'Film.Half.Over-Under.1080p', 'Film OU',
    'Film (Top/Bottom) 2160p', 'Film.Name.3D.BluRay', 'Film.FullOU.1080p',
    'Фильм [Горизонтальная стереопара]', 'Фильм.3Д.1080p', 'Фильм (стерео-пара)',
  ].map(title => row(list, title));
  const mono = [
    'Film 1920x1080', 'Film 3840x2160 4K HDR', 'Film.1080p.WEB-DL',
    'Film.SBStudio.3DPrint', 'Film.OUniversal', 'L\\'amour ou la mort 1080p', 'LA VIE OU LA MORT 1080p',
    'Film 3D 2D edition 1080p', '2D Film 4K',
    'Фильм 2Д 1080p', 'Фильм звук стерео', 'Курс 3Дизайна',
  ].map(title => row(list, title));
  const addon = row(list, 'Addon release (Full SBS)', true);
  const alreadyHidden = row(list, 'Hidden source');
  alreadyHidden.style.display = 'none';

  chip.click();
  verify(chip.getAttribute('aria-pressed') === 'true', 'pressed state');
  for (const release of [...stereo, addon]) verify(visible(release), release.textContent);
  for (const release of mono) verify(!visible(release), release.textContent);
  let selected = false;
  mono[0].onclick = () => { selected = true; };
  mono[0].click();
  verify(!selected, 'hidden source cannot be opened by remote focus');
  verify(visible(document.getElementById('outside')) && visible(list.querySelector('.library-row')), 'scope');
  verify(status.textContent === '', 'matches clear status');

  const arriving = row(list, 'Film.4K');
  await tick();
  verify(!visible(arriving), 'unmatched late result');
  arriving.firstChild.textContent = 'Film.4K.HSBS';
  await tick();
  verify(visible(arriving), 'updated title reclassified');
  for (const release of [...stereo, addon, arriving]) release.remove();
  const loader = document.createElement('div');
  loader.className = 'sources__state--loading';
  list.append(loader);
  await tick();
  verify(status.textContent === '', 'pending results');
  loader.remove();
  await tick();
  verify(!!status.textContent, 'no match status');

  chip.click();
  verify(mono.every(visible) && !visible(alreadyHidden), 'restore stock results');
  mono[0].click();
  verify(selected, 'restored source opens as usual');
  verify(chip.getAttribute('aria-pressed') === 'false' && !status.textContent, 'restore state');
  chip.click();
  first.remove();
  const second = document.createElement('section');
  second.className = 'sources player__sources';
  second.innerHTML = '<div class="sources__controls"></div><div class="sources__list"></div>';
  row(second.querySelector('.sources__list'), 'Addon 3D', true);
  app.append(second);
  await tick();
  const secondChip = second.querySelector('.tt-vr-stereo');
  verify(!registered.has(chip) && registered.has(secondChip), 'in-player picker and focus cleanup');
  verify(secondChip.getAttribute('aria-pressed') === 'false', 'new picker starts with all results');
  verify(mono.every(visible), 'detached stock rows restored');
  document.title = 'PASS';
})().catch(error => { document.title = 'FAIL ' + error.message; });
"""

with tempfile.TemporaryDirectory() as work:
    directory = Path(work)
    test = directory / 'vr_sources.html'
    for locale in ('en', 'ru', 'zh-rCN'):
        script = localize(SCRIPT, locale)
        test.write_text(FIXTURE + '<script>\n' + script * 2 + CHECKS + '</script>', encoding='utf-8')
        result = subprocess.check_output([
            os.environ['CHROME'], '--disable-background-networking', '--disable-dev-shm-usage',
            '--disable-gpu', '--host-resolver-rules=MAP * ~NOTFOUND',
            '--user-data-dir=' + str(directory / 'profile'), '--virtual-time-budget=1000',
            '--dump-dom', test.as_uri(),
        ], timeout=20, stderr=subprocess.DEVNULL).decode()
        title = html.unescape(re.search(r'<title>(.*?)</title>', result)[1])
        print(locale, title)
        if title != 'PASS':
            raise SystemExit(1)
