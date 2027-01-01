"""Validate the offline cinema mock-up using the existing CI Chrome. Optionally export the single file."""
import base64
import html
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

root = Path(__file__).resolve().parents[1]
src = root / 'docs/vr'
page = (src / 'index.html').read_text()
for asset, mime in [('cinema.png', 'image/png'), ('../../app/src/main/res/font/onest.ttf', 'font/ttf')]:
    uri = 'data:' + mime + ';base64,' + base64.b64encode((src / asset).read_bytes()).decode()
    page = page.replace(f'url({asset})', f'url({uri})')

notice = (root / 'app/src/main/assets/licenses/Onest-OFL.txt').read_text()
page += '\n<!--\n' + notice.replace('--','==') + '\n-->\n'
checks = """
const click = c => document.querySelector('[data-cmd="'+c+'"]').click()
const verify = (ok,label) => {if(!ok) throw Error(label)}
try {
 verify(document.querySelector('header').scrollWidth<=document.querySelector('header').clientWidth+1,'header')
 verify(getComputedStyle(document.querySelector('.hero .artwork')).backgroundImage.startsWith('url('),'cover image')
 verify(time(6660)==='1:51:00','duration')
 click('search'); el('query').value='льда'; el('query').dispatchEvent(new Event('input',{bubbles:true}))
 verify(document.querySelectorAll('.tile').length===1,'filter')
 click('open2'); click('save'); click('list'); verify(document.querySelectorAll('.tile').length===3,'watchlist')
 click('home'); click('watch'); click('toggle'); click('fwd'); verify(pos[2]===870&&paused,'seek')
 click('browse'); click('choose1'); click('close'); verify(id===2&&paused&&pos[2]===870,'cancel')
 click('browse'); click('choose1'); click('replace'); verify(id===1&&!paused,'replace')
 click('cc'); click('grow'); verify(size===110&&document.querySelector('.subtitle'),'controls')
 click('reset'); verify(size===100,'center')
 click('exit'); click('star'); verify(!film&&tab==='star','return')
 document.title='PASS'
} catch(err){document.title='FAIL '+err}
"""
with tempfile.TemporaryDirectory() as work:
    test = Path(work) / 'demo.html'
    test.write_text(page.replace('</script>', checks+'</script>'))
    for resolution in ('390,844','768,1024','1280,820','1024,560','1920,1080'):
        result = subprocess.check_output([os.environ['CHROME'], '--disable-background-networking',
            '--disable-dev-shm-usage','--disable-gpu','--host-resolver-rules=MAP * ~NOTFOUND',
            '--user-data-dir='+work+'/profile', '--window-size='+resolution,'--dump-dom',test.as_uri()],
            timeout=20,stderr=subprocess.DEVNULL).decode()
        title = html.unescape(re.search('<title>(.*?)</title>',result)[1])
        print(resolution,title)
        if title != 'PASS':
            raise SystemExit(1)
if len(sys.argv)>1:
    Path(sys.argv[1]).write_text(page)
