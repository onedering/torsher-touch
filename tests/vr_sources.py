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
let afterNavigation;
app.__vue_app__ = {
  directive: name => name === 'focusable' ? directive : undefined,
  config: { globalProperties: { $router: { afterEach: hook => { afterNavigation = hook; } } } },
};
function navigate(hash) {
  history.pushState(null, '', hash);
  afterNavigation();
}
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
    'Ready Player One 2018 (1080p24fpsH264FullSBS3D).mkv',
    'Film.2160pH2653DHalfSBS.mkv', 'Film.1080p24fpsHEVCFullOU3D.mkv', 'Film.1080pHalfTopBottom3D.mkv',
    'Film.SBS.OU.3D', 'Film OU.MKV', '电影.1080p.左右3D', '电影.[上下格式]',
    'Фильм [Горизонтальная стереопара]', 'Фильм.3Д.1080p', 'Фильм (стерео-пара)',
    'Фильм [Вертикальная стерео-пара]',
  ].map(title => row(list, title));
  const mono = [
    'Film 1920x1080', 'Film 3840x2160 4K HDR', 'Film.1080p.WEB-DL', 'Film 360p',
    'Film.SBStudio.3DPrint', 'Film.OUniversal', 'L\\'amour ou la mort 1080p', 'LA VIE OU LA MORT 1080p',
    'L_amour_ou_la_mort.1080p', 'Film 3D 2D edition 1080p', '2D Film 4K',
    'Film.1080pH264FullSBS3D2D.mkv', 'Film.H264FullSBS3DPrint.mkv', 'Film.SBS.OU.mkv',
    'Фильм 2Д 1080p', 'Фильм звук стерео', 'Курс 3Дизайна',
  ].map(title => row(list, title));
  const addon = row(list, 'Addon release (Full SBS)', true);
  const alreadyHidden = row(list, 'Hidden source');
  alreadyHidden.style.display = 'none';

  chip.click();
  verify(chip.getAttribute('aria-pressed') === 'true', 'pressed state');
  verify(window.touchVrMatch === undefined && window.touchVrLabels === undefined, 'ordinary screen does not report a match');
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

  navigate('#/title/old/sources?touchStereo=0');
  await tick();
  verify(secondChip.getAttribute('aria-pressed') === 'false', 'requires explicit preset value');
  navigate('#/title/tmdb%3Amovie%3A42/sources?season=1&touchStereo=1');
  const third = document.createElement('section');
  third.className = 'sources';
  third.innerHTML = '<div class="sources__controls"></div><div class="sources__list">' +
    '<div class="sources__state--loading"></div></div>';
  app.append(third);
  await tick();
  const thirdChip = third.querySelector('.tt-vr-stereo');
  const thirdList = third.querySelector('.sources__list');
  verify(thirdChip.getAttribute('aria-pressed') === 'true', 'async panel starts with preset enabled');
  verify(secondChip.getAttribute('aria-pressed') === 'false', 'preset does not affect the player picker');
  verify(window.touchVrMatch === undefined, 'loader does not report a match');
  thirdList.firstChild.remove();
  const resolution = row(thirdList, 'Feature 360p');
  const flat = row(thirdList, 'Feature 2D OU');
  await tick();
  verify(!visible(resolution) && !visible(flat) && window.touchVrMatch === undefined, 'ordinary rows do not match');
  const release = row(thirdList, 'Ready Player One 2018 (1080p24fpsH264FullSBS3D).mkv');
  await tick();
  verify(visible(release) && window.touchVrMatch === 'tmdb:movie:42', 'matching row reports decoded ID');
  verify(window.touchVrLabels.join() === 'SBS', 'compact release reports SBS without a generic label');
  row(thirdList, 'Feature (HalfSBS3D)');
  row(thirdList, 'Feature.1080p24fpsHEVCFullOU3D.mkv');
  row(thirdList, 'Feature.3D', true);
  await tick();
  verify(window.touchVrLabels.join() === 'SBS,OU,3D', 'asynchronous results report each distinct layout');

  thirdChip.click();
  const anotherFlat = row(thirdList, 'Feature 1080p');
  await tick();
  verify(thirdChip.getAttribute('aria-pressed') === 'false' && visible(anotherFlat), 'manual override survives updates');
  delete window.touchVrMatch;
  window.touchVrPresetRefresh();
  verify(thirdChip.getAttribute('aria-pressed') === 'true' && !visible(anotherFlat), 'same-hash re-search re-enables preset');
  verify(window.touchVrMatch === 'tmdb:movie:42', 'same-hash re-search reports the current list');
  verify(window.touchVrLabels.join() === 'SBS,OU,3D', 'same-hash re-search reports the current labels');

  navigate('#/title/another/sources?touchStereo=1');
  verify(window.touchVrMatch === undefined && window.touchVrLabels === undefined && !visible(release), 'stale stereo row does not match the next request');
  const replacement = row(thirdList, 'Another Feature.3D', true);
  await tick();
  verify(window.touchVrMatch === 'another' && visible(replacement), 'new result on reused panel reports next title');
  verify(window.touchVrLabels.join() === '3D', 'next title only reports its own labels');
  thirdChip.click();
  verify(thirdChip.getAttribute('aria-pressed') === 'false', 'second title can turn preset off');
  navigate('#/title/another/files/123?touchStereo=1');
  verify(window.touchVrMatch === 'another', 'match remains available on native return');
  verify(window.touchVrLabels.join() === '3D', 'labels remain available on native return');
  verify(thirdChip.getAttribute('aria-pressed') === 'false' && visible(anotherFlat), 'flag on another screen does not filter');
  third.remove();
  await tick();
  location.hash = '#/title/another/sources?touchStereo=1';
  app.append(third);
  await tick();
  verify(third.querySelector('.tt-vr-stereo').getAttribute('aria-pressed') === 'true', 're-entry resets the manual override');
  verify(window.touchVrMatch === 'another', 'cached matching row can report for re-entered title');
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
