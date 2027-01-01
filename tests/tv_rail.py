"""Remote focus across the native shortcuts and the Torsher 1.12 home rail."""
import html
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

from web_labels import localize

css = Path(sys.argv[1]).read_text()
scope = re.search(r'\.rail__items\[(data-v-\w+)\]', css)[1]
about_scope = re.search(r'\.about__app\[(data-v-\w+)\]', css)[1]
asset = Path('app/src/tvPreview/assets/tv-rail.js').read_text()
labels = ['Поиск', 'Главное', 'Фильмы', 'Сериалы', 'Каталог', 'Моё', 'Библиотека',
          'Профиль', 'Комната', 'Настройки', 'О приложении']
rows = ''.join(
    f'<button data-focusable {scope} class="rail__item {"rail__item--current" if i == 1 else ""}">'
    f'<span style="width:1em">·</span><span {scope} class="rail__label">{label}</span></button>'
    for i, label in enumerate(labels)
)
fixture = f'''<!doctype html><meta charset="utf-8"><title>INCOMPLETE</title><style>{css}</style>
<div id="app"><main class="home"><nav {scope} class="rail rail--open">
<div {scope} data-focus-section="rail-home" class="rail__items">
<div {scope} class="rail__brand">Torsher</div>{rows}</div></nav></main></div>
<script>
const messages = [];
window.torsherBridge = {{postMessage: x => messages.push(JSON.parse(x).type)}};
const stock = [...document.querySelectorAll('button')];
let index = 1;
window.addEventListener('keydown', e => {{
  if (e.keyCode === 38 || e.keyCode === 40) stock[index += e.keyCode === 38 ? -1 : 1].focus();
  if (e.keyCode === 13) messages.push('unexpected');
}});
{localize(asset)}
{localize(asset)}
</script>'''
test = """
const errors = [];
function check(ok, error) { if (!ok) errors.push(error); }
function key(code, repeat = false) {
  const e = new KeyboardEvent('keydown', { bubbles:true, cancelable:true, repeat });
  Object.defineProperty(e, 'keyCode', {value:code});
  document.activeElement.dispatchEvent(e);
}
const links = [...document.querySelectorAll('[data-touch-shortcut]')];
const selected = el => check(document.activeElement === el, el.textContent);
stock[1].focus();
key(40); selected(links[0]); key(13); key(13, true);
key(38); selected(stock[1]); key(40); key(40); selected(links[1]); key(13);
key(40); selected(stock[2]); key(38); selected(links[1]);
key(40); selected(stock[2]); key(38); key(38); key(38); selected(stock[1]);
key(38); selected(stock[0]); key(40); selected(stock[1]); key(40);
check(links.length === 2 && messages.join() === 'touch.tv.picker,touch.tv.player', 'bridge');
check(stock[stock.length - 1].getBoundingClientRect().bottom <= innerHeight, 'bottom clipped');
for (const link of links) {
  const label = link.querySelector('.rail__label');
  check(label.scrollWidth <= label.clientWidth + 1, 'clipped: ' + label.textContent);
  check(link.getBoundingClientRect().height >= innerHeight * .045, 'shortcut too small');
}
// The Android route event can precede Vue's render, including on pushState.
const app = document.getElementById('app');
const route = () => window.dispatchEvent(new Event('tt-tv-route'));
window.TorsherShell = Object.freeze({version:'1.12.0-023'});
location.hash = '/about?source=rail';
route();
app.innerHTML = '<main ABOUT_SCOPE class="screen about"><h1 ABOUT_SCOPE class="about__app">Torsher</h1>' +
  '<p ABOUT_SCOPE class="about__muted">© 2026 Anton Reshetov</p>' +
  '<dl ABOUT_SCOPE class="facts"><dt>Версия</dt><dd>1.12.0</dd></dl><button>Назад</button></main>';
const back = app.querySelector('button');
back.focus();
Promise.resolve().then(() => {
  const credit = app.querySelector('[data-touch-credit]');
  check(credit && credit.textContent === 'Torsher Touch TV 1.12.0-023 · Автор адаптации · onedering', 'client credit');
  check(credit && credit.scrollWidth <= credit.clientWidth && credit.getBoundingClientRect().bottom < innerHeight, 'credit clipped');
  check(app.querySelector('p').textContent === '© 2026 Anton Reshetov' &&
        app.querySelector('dd').textContent === '1.12.0', 'server details changed');
  route();
  check(app.querySelectorAll('[data-touch-credit]').length === 1, 'duplicate');
  selected(back);
  location.hash = '/settings';
  route();
  if (credit) credit.remove();
  return Promise.resolve();
}).then(() => {
  check(!app.querySelector('[data-touch-credit]'), 'credit outside About');
  document.title = JSON.stringify(errors);
});
"""
with tempfile.TemporaryDirectory() as work:
    page = Path(work) / 'rail.html'
    page.write_text(fixture + '<script>' + test.replace('ABOUT_SCOPE', about_scope) + '</script>')
    for width, height in [(960, 540), (1280, 720), (1920, 1080)]:
        cmd = [os.environ['CHROME'], '--disable-gpu', '--disable-background-networking',
               '--host-resolver-rules=MAP * ~NOTFOUND', f'--user-data-dir={work}/profile',
               f'--window-size={width},{height}', '--virtual-time-budget=900']
        dom = subprocess.check_output(cmd + ['--dump-dom', page.as_uri()], stderr=subprocess.DEVNULL, timeout=15).decode()
        result = html.unescape(re.search(r'<title>(.*?)</title>', dom)[1])
        print(width, height, result)
        if result != '[]':
            raise SystemExit(1)
