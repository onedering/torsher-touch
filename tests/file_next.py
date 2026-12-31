"""Run the shared Android WebView continuation contract without a real account."""
from pathlib import Path
import html
import os
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / 'app/src/main/assets'
ORDER = (ASSETS / 'file-order.js').read_text()
NEXT = (ASSETS / 'file-next.js').read_text()
TESTS = (ROOT / 'tests/file_order.js').read_text()
PAGE = """<!doctype html><meta charset="utf-8"><title>INCOMPLETE</title>
<div id="app"><main class="player"><video class="player__video"></video>
<b class="osd__remaining">0:00</b></main></div>"""
CASES = """
(async () => {
  const video = document.querySelector('video');
  const end = () => video.dispatchEvent(new Event('ended'));
  const check = (v, why) => {if (!v) throw Error(why)};
  const calls = [], routes = [];
  const route = '#/play/release-1/2?title=tmdb%3Atv%3A123';
  const base = [{fileIndex:2,name:'1ACV03 «Starlight» [Amber]',size:3e8},
                {fileIndex:3,name:'Trailer',size:1e7},
                {fileIndex:7,name:'1ACV04 «Daybreak» [Amber]',size:3e8}];
  let auto = true, status = 'ready', files = base, selected = true, hold;
  const router = {replace: r => routes.push(r)};
  document.querySelector('#app').__vue_app__ = {config:{globalProperties:{$router:router}}};
  window.fetch = async (url, opts) => {
    check(opts.mode === 'same-origin' && opts.credentials === 'same-origin', 'origin');
    const path = decodeURIComponent(url.pathname.split('/api/')[1]);
    calls.push(path);
    if (path === 'profiles') return {ok:true,json:async()=>({currentId:'a',selected,
      items:[{id:'b',player:{autoNext:!auto}},{id:'a',player:{autoNext:auto}}]})};
    check(path === 'titles/tmdb:tv:123/files/release-1','unexpected request');
    if (hold) await hold;
    return {ok:status!=='denied',json:async()=>({files,status})};
  };
  Object.defineProperties(video,{ended:{value:true,writable:true},currentTime:{value:1200,writable:true},
    duration:{value:1200}});
  const settle = () => new Promise(resolve=>setTimeout(resolve,10));
  async function run(label, hash=route, expected=0, after=()=>{}) {
    calls.length=0; routes.length=0;
    history.replaceState(null,'',hash);
    end(); end();
    await settle(); after(); await settle();
    check(routes.length === expected,label+' routes '+JSON.stringify(routes));
    check(calls.length <= 2,label+' duplicate lookup');
  }
  await run('unmatched production episode',route,1);
  check(routes[0].path==='/play/release-1/7' && routes[0].query.title==='tmdb:tv:123' &&
        routes[0].query.start==='0' && !routes[0].query.episode,'wrong continuation');
  for(const hash of [route+'&season=1&episode=3',route+'&season=0&episode=1',
    route.replace('tv','movie'),route+'&cycleId=5','#/play/library/room','#/play/addon/2']) {
    await run('reserved route',hash); check(!calls.length,'lookup for reserved route');
  }
  auto=false; await run('disabled'); check(calls.length===1,'disabled files request'); auto=true;
  selected=false;await run('signed out');selected=true;
  files=[base[0]];await run('end of pack');
  files=[{...base[0],season:1,episode:3},base[2]];await run('known current');
  files=base;status='denied';await run('denied');status='resolving';await run('pending');status='ready';
  video.currentTime=900;await run('early EOF');video.currentTime=1200;
  video.ended=false;await run('false event');video.ended=true;
  document.querySelector('b').textContent='-0:52';await run('early HLS EOF');
  document.querySelector('b').textContent='0:00';
  for(const event of ['playing','seeking','emptied','error','keydown','pointerdown','popstate','hashchange']) {
    let finish;
    hold=new Promise(r=>finish=r);
    await run('cancel '+event,route,0,()=>{video.dispatchEvent(new Event(event));finish()});
  }
  hold=null;
  await run('after cancel',route,1);
  document.title='PASS';
})().catch(error=>document.title=String(error));
"""
with tempfile.TemporaryDirectory() as work:
    page = Path(work) / 'index.html'
    page.write_text(PAGE + '<script>\n' + '\n;'.join([ORDER, TESTS, NEXT, NEXT, CASES]) + '</script>')
    args = [os.environ['CHROME'], '--disable-dev-shm-usage', '--disable-gpu',
            '--disable-background-networking', '--host-resolver-rules=MAP * ~NOTFOUND',
            f'--user-data-dir={work}/profile', '--virtual-time-budget=3000', '--dump-dom', page.as_uri()]
    dom = subprocess.check_output(args, timeout=15).decode()
    result = html.unescape(re.search(r'<title>(.*?)</title>', dom)[1])
    print("Shared TV/mobile file continuation:", result)
    if result != 'PASS':
        raise SystemExit(1)
