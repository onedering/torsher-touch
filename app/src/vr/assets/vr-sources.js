// The storefront already loads and arranges the releases. Narrow that list in place.
(() => {
  const app = document.getElementById('app');
  if (!app || document.getElementById('tt-vr-sources-style')) return;

  const separator = '[\\s._/-]';
  const packing = '(?:half|full|[hf])' + separator + '*';
  const phrase = name => name.replaceAll(' ', separator + '*');
  const videoTag = '[1-9][0-9]{2,3}[pi]|[248]k|[0-9]{2,3}fps|' +
    'bluray|bdremux|web[._-]?(?:dl|rip)|[hx][._-]?26[45]|hevc|avc|av1';
  const shortOu = 'ou|tab|tb|bt';
  const stereoPair = phrase('стерео пара');
  // Keep the release-name rules in sync with VrFormat.kt.
  const token = (pattern, flags = 'iu') =>
    new RegExp('(?<![\\p{L}\\p{N}])(?:' + pattern + ')(?![\\p{L}\\p{N}])', flags);
  const compactLayout = 'sbs|sidebyside|overunder|topbottom|bottomtop|' + shortOu;
  const compactPart = '(?:' + videoTag + '|[23][dд]|(?:half|full|[hf])?(?:' + compactLayout + ')' +
    '|左右(?:格式|分屏)?|上下(?:格式|分屏)?)';
  const compactRelease = token(compactPart + '{2,}', 'giu');
  const compactPieces = new RegExp(compactPart, 'giu');
  const videoExtension = /\.(?:mkv|mk3d|mp4|m4v|avi|mov|webm|wmv|ts|m2ts|mpg|mpeg)\s*$/iu;
  const sbsLayout = token(
    '(?:' + packing + ')?(?:sbs|' + phrase('side by side') + ')|' +
    [phrase('left right'), phrase('right left'), '(?:горизонтальная|гор)' + separator + '+' + stereoPair,
      '左右(?:格式|分屏)'].join('|'),
  );
  const ouWords = ['over under', 'top bottom', 'bottom top'].map(phrase).join('|');
  const ouLayout = token(
    packing + '(?:' + shortOu + '|' + ouWords + ')|' + ouWords +
    '|(?:вертикальная|верт)' + separator + '+' + stereoPair + '|上下(?:格式|分屏)',
  );
  const uppercaseSbs = token('LR|RL', 'u');
  const uppercaseOuSuffix = token('(?:OU|TB|TAB|BT)(?=\\s*$)', 'u');
  const mono = token('2[dд]');
  const stereo = token('3[dд]|' + stereoPair);

  // Bare short tags can be words in a title.
  function contextualLayout(layout) {
    const context = '(?:' + videoTag + '|3[dд]|(?:' + packing + ')?sbs)';
    const tag = '(?:' + layout + ')';
    return token(context + separator + '+' + tag + '|' + tag + separator + '+' + context +
      '|(?<=_)' + tag + '(?=\\s*$)|(?<=\\[)\\s*' + tag + '\\s*(?=\\])|(?<=\\()\\s*' + tag + '\\s*(?=\\))');
  }
  const shortSbs = contextualLayout('lr|rl|左右');
  const contextualOu = contextualLayout(shortOu + '|上下');

  function sourceLabel(title) {
    // Split runs such as 1080p24fpsH264FullSBS3D only if every part is a release tag.
    const name = title.replace(videoExtension, '').replace(compactRelease, run => run.match(compactPieces).join(' '));
    if (mono.test(name)) return null;
    const sbs = sbsLayout.test(name) || uppercaseSbs.test(name) || shortSbs.test(name);
    const ou = ouLayout.test(name) || contextualOu.test(name) || uppercaseOuSuffix.test(name);
    if (sbs !== ou) return sbs ? 'SBS' : 'OU';
    return stereo.test(name) ? '3D' : null;
  }

  const style = document.createElement('style');
  style.id = 'tt-vr-sources-style';
  style.textContent = [
    '#app .sources [data-tt-vr-excluded] { display: none !important }',
    '#app .sources .tt-vr-stereo { flex: 0 0 auto }',
    '#app .sources .tt-vr-stereo[aria-pressed="true"] { box-shadow: inset 0 0 0 2px var(--color-accent) }',
    '#app .sources .tt-vr-stereo-message:not(:empty) { margin: 0 0 8px; color: var(--color-text-dim) }',
  ].join('\n');
  document.head.append(style);

  const rowsSelector = '.source, .sources__addon';
  const panels = new Map();
  let routeHash;
  let presetId = null;
  let presetEnabled = false;
  let reportedMatch = false;
  let staleRows = new WeakMap();

  function stereoTitle(hash) {
    const route = /^#\/title\/([^/?#]+)\/sources\?([^#]*)(?:#.*)?$/.exec(hash);
    if (!route || new URLSearchParams(route[2]).get('touchStereo') !== '1') return null;
    try {
      return decodeURIComponent(route[1]);
    } catch {
      return null;
    }
  }

  function syncPreset() {
    const hash = location.hash;
    if (hash === routeHash) return;
    routeHash = hash;
    presetId = stereoTitle(hash);
    presetEnabled = presetId !== null;
    if (!presetEnabled) return;

    delete window.touchVrMatch;
    delete window.touchVrLabels;
    reportedMatch = false;
    staleRows = new WeakMap();
    // Vue can change the route before it replaces the previous source list.
    for (const { rows } of panels.values()) {
      for (const [row, name] of rows) staleRows.set(row, name);
    }
  }

  // The storefront's remote can dispatch a click to a previously focused row.
  // A row hidden by this filter should never start playback.
  app.addEventListener('click', event => {
    if (event.target.closest?.('[data-tt-vr-excluded]')) {
      event.preventDefault();
      event.stopImmediatePropagation();
    }
  }, true);

  function apply(state) {
    const active = state.button.getAttribute('aria-pressed') === 'true';
    const { list, status } = state;
    const rows = new Map();
    const labels = new Set();
    for (const row of list.querySelectorAll(rowsSelector)) {
      const name = row.querySelector('.source__name, .sources__addon-name')?.textContent ?? '';
      rows.set(row, name);
      const current = !state.preset || staleRows.get(row) !== name;
      const label = active && current ? sourceLabel(name) : null;
      if (label) labels.add(label);
      row.toggleAttribute('data-tt-vr-excluded', active && !label);
    }
    state.rows = rows;
    const message = active && !labels.size && !list.querySelector('.sources__state--loading')
      ? ttText.vr_sources_stereo_empty : '';
    if (status.textContent !== message) status.textContent = message;
    return labels;
  }

  function add(controls, list) {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'chip action-button tt-vr-stereo';
    button.setAttribute('aria-label', ttText.vr_sources_stereo);
    button.setAttribute('aria-pressed', 'false');
    button.textContent = '3D';
    controls.append(button);
    // Reuse the storefront directive so the chip participates in arrow navigation.
    const focusable = app.__vue_app__?.directive?.('focusable');
    focusable?.mounted?.(button);
    const status = document.createElement('p');
    status.className = 'tt-vr-stereo-message';
    status.setAttribute('role', 'status');
    controls.after(status);
    const state = { button, list, status, focusable, preset: false, rows: new Map() };
    button.onclick = () => {
      const active = button.getAttribute('aria-pressed') === 'true';
      if (state.preset) {
        presetEnabled = !active;
        refresh();
      } else {
        button.setAttribute('aria-pressed', String(!active));
        apply(state);
      }
    };
    return state;
  }

  function refresh() {
    syncPreset();
    const presetLabels = new Set();
    for (const [panel, state] of panels) {
      if (app.contains(panel) && panel.contains(state.button) && panel.contains(state.list)) continue;
      state.focusable?.beforeUnmount?.(state.button);
      state.button.remove();
      state.status.remove();
      for (const row of state.list.querySelectorAll('[data-tt-vr-excluded]')) {
        row.removeAttribute('data-tt-vr-excluded');
      }
      panels.delete(panel);
    }
    for (const panel of app.querySelectorAll('.sources')) {
      const preset = presetId !== null && !panel.classList.contains('player__sources');
      let state = panels.get(panel);
      if (!state) {
        const controls = panel.querySelector('.sources__controls');
        const list = panel.querySelector('.sources__list');
        if (!controls || !list || (!preset && !controls.querySelector('.chip') && !list.querySelector('.sources__addon'))) continue;
        state = add(controls, list);
        panels.set(panel, state);
      }
      if (preset || state.preset) state.button.setAttribute('aria-pressed', String(preset && presetEnabled));
      state.preset = preset;
      const labels = apply(state);
      if (preset) for (const label of labels) presetLabels.add(label);
    }
    if (presetLabels.size) {
      window.touchVrLabels = [...presetLabels];
      if (!reportedMatch) {
        window.touchVrMatch = presetId;
        reportedMatch = true;
      }
    }
  }

  window.touchVrPresetRefresh = () => {
    syncPreset();
    if (presetId === null) return;
    delete window.touchVrMatch;
    delete window.touchVrLabels;
    reportedMatch = false;
    presetEnabled = true;
    refresh();
  };
  window.addEventListener('hashchange', refresh);
  app.__vue_app__?.config?.globalProperties?.$router?.afterEach?.((_to, _from, failure) => {
    if (!failure) refresh();
  });
  new MutationObserver(records => {
    if (records.some(({ target, addedNodes, removedNodes }) => {
      const element = target.nodeType === Node.ELEMENT_NODE ? target : target.parentElement;
      return element?.closest('.sources') ||
        [...addedNodes, ...removedNodes].some(node => node.matches?.('.sources') || node.querySelector?.('.sources'));
    })) refresh();
  }).observe(app, { subtree: true, childList: true, characterData: true });
  refresh();
})();
