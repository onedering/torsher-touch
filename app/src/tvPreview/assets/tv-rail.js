// Home keeps its stock Vue focus engine. Intercept only the gap after Home.
(() => {
  const app = document.querySelector('#app');
  if (!app || window.ttTvRail || !window.torsherBridge) return;
  window.ttTvRail = true;
  const onHome = () => ['', '#', '#/'].includes(location.hash.split('?')[0]);
  const selector = 'main.home .rail__items[data-focus-section="rail-home"]';
  const actions = [
    ['picker', ttText.pick_heading, 'M10 3Q10 10 3 12Q10 13 10 21Q11 13 18 12Q11 10 10 3ZM18 2V8M15 5H21'],
    ['player', ttText.nav_player, 'M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12ZM10 8L16 12L10 16Z']
  ];
  let rail, above, below, anchor;
  const links = [];
  function install() {
    const row = app.querySelector(selector);
    if (!row || (row === rail && links.every(button => button.parentNode === row))) return;
    const home = row.querySelector('button.rail__item--current[data-focusable]');
    const movies = home && home.nextElementSibling;
    if (!movies || !movies.matches('button.rail__item[data-focusable]')) return;
    rail = row;
    above = home;
    below = movies;
    anchor = null;
    links.length = 0;
    for (const [action, label, path] of actions) {
      // Preserve Vue's scoped CSS attributes, without copying IDs or engine state.
      const button = document.createElement('button');
      button.type = 'button';
      button.tabIndex = -1;
      button.className = 'rail__item';
      button.dataset.touchShortcut = action;
      button.setAttribute('aria-label', label);
      const caption = document.createElement('span');
      caption.className = 'rail__label';
      for (const name of home.getAttributeNames().filter(key => key.startsWith('data-v-'))) {
        button.setAttribute(name, '');
        caption.setAttribute(name, '');
      }
      button.innerHTML = '<svg aria-hidden="true" style="width:1em;height:1em;flex:none" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round"><path d="' + path + '"/></svg>';
      caption.textContent = label;
      button.append(caption);
      button.addEventListener('click', () => {
        if (onHome() && button.isConnected) {
          window.torsherBridge.postMessage(JSON.stringify({ type: 'touch.tv.' + action }));
        }
      });
      links.push(button);
      row.insertBefore(button, movies);
    }
    // Reserve room for the guest and watch-together actions on the tallest rail.
    const count = row.querySelectorAll('button.rail__item').length;
    row.style.setProperty('--rail-circle', 'calc(var(--u) * ' + (count > 12 ? 52 : 56) + ')');
  }

  const onAbout = () => location.hash.split('?')[0] === '#/about';
  function showClient() {
    const credit = app.querySelector('main.about > .about__app + p.about__muted');
    if (!credit || (credit.nextElementSibling && credit.nextElementSibling.hasAttribute('data-touch-credit'))) return;
    const line = document.createElement('div');
    line.dataset.touchCredit = '';
    line.style.margin = '0 0 var(--space-4, .6em)';
    line.style.color = 'var(--color-text-muted, inherit)';
    const name = document.createElement('strong');
    name.style.color = 'var(--color-text, inherit)';
    const version = window.TorsherShell && window.TorsherShell.version;
    name.textContent = ['Torsher Touch TV', version].filter(Boolean).join(' ');
    line.append(name, ' · ' + ttText.about_port_author);
    credit.after(line);
  }

  const watch = new MutationObserver(() => {
    if (onAbout()) showClient();
    else if (!onHome()) watch.disconnect();
    else if (!rail || !rail.isConnected || links.some(button => !button.isConnected)) install();
  });
  function route() {
    watch.disconnect();
    if (onHome() || onAbout()) {
      if (onAbout()) showClient();
      else install();
      watch.observe(app, { childList: true, subtree: true });
    }
  }
  window.addEventListener('hashchange', route);
  window.addEventListener('tt-tv-route', route);
  // Vue Router can use pushState without a hashchange. Install on focus as well.
  window.addEventListener('focusin', event => {
    if (event.target.closest && event.target.closest(selector) && onHome()) install();
  });
  route();

  window.addEventListener('keydown', event => {
    if (!onHome() || !rail || !rail.isConnected || !rail.contains(document.activeElement)) return;
    const current = document.activeElement;
    const index = links.indexOf(current);
    const key = ({ 13:'Enter', 38:'ArrowUp', 40:'ArrowDown' })[event.keyCode] || event.key;
    const step = key === 'ArrowDown' ? 1 : key === 'ArrowUp' ? -1 : 0;
    let next;
    if (index < 0) {
      if (!(current === above && step === 1 || current === below && step === -1)) return;
      anchor = current;
      next = step === 1 ? links[0] : links[1];
    } else if (step) {
      next = links[index + step];
      if (!next) {
        // Crossing both shortcuts needs one stock step. Reversing needs none.
        const edge = step === 1 ? below : above;
        (anchor || above).focus({preventScroll:true});
        if (edge !== (anchor || above)) return;
      }
    } else if (key === 'Enter' || key === 'Accept') {
      if (!event.repeat) current.click();
    } else return;
    event.preventDefault();
    event.stopImmediatePropagation();
    if (next) next.focus({preventScroll:true});
  }, true);
})();
