// The server handles playback and maintains the current TV focus section.
(() => {
  const root = document.querySelector('#app');
  if (!root || window.ttTvPlayer) return;
  window.ttTvPlayer = true;

  const style = document.createElement('style');
  style.textContent = `
    /* Full-viewport surfaces are never selectable TV controls. */
    #app .player:focus, #app .player .player__video:focus, #app .player .osd:focus {
      outline: none !important;
      box-shadow: none !important;
    }
    .osd > .tt-tv-transport {
      position: absolute;
      top: 50%;
      left: 50%;
      display: flex;
      align-items: center;
      transform: translate(-50%, -50%);
      pointer-events: none;
    }
    .osd > .tt-tv-transport[hidden] { display: none; }
    .tt-tv-transport > button {
      position: relative;
      display: flex;
      justify-content: center;
      align-items: center;
      width: calc(var(--u, 1px) * 144);
      height: calc(var(--u, 1px) * 144);
      min-width: 48px;
      min-height: 48px;
      margin: 0 calc(var(--u, 1px) * 54);
      padding: 0;
      border: 2px solid rgba(255, 255, 255, .9);
      border-radius: 50%;
      background: rgba(0, 0, 0, .64);
      color: #fff;
      font: inherit;
      cursor: pointer;
    }
    .osd--visible > .tt-tv-transport > button { pointer-events: auto; }
    .tt-tv-transport > button:focus {
      outline: none;
      border-color: var(--color-accent, #ffd36b);
      background: var(--color-accent, #ffd36b);
      color: var(--color-accent-ink, #17120a);
      box-shadow: 0 0 0 3px rgba(0, 0, 0, .72);
    }
    .tt-tv-transport svg { width: 58%; height: 58%; }
    .tt-tv-transport span {
      position: absolute;
      top: 51%;
      left: 50%;
      transform: translate(-50%, -50%);
      font-family: inherit;
      font-size: calc(var(--u, 1px) * 24);
      font-weight: 700;
    }
  `;
  document.head.append(style);

  const rewind = 227;
  const playPause = 179;
  const forward = 228;
  const skip = '<path d="M11 9H4V2M4 9a15 15 0 1 1-1 13" fill="none" stroke="currentColor" stroke-width="2.7" stroke-linecap="round" stroke-linejoin="round"/>';
  const pause = '<path d="M8 5h6v24H8zm12 0h6v24h-6z"/>';
  const play = '<path d="M7 3v28l23-14z"/>';
  const icon = path => '<svg aria-hidden="true" viewBox="-1 -1 36 36" fill="currentColor">' + path + '</svg>';

  const overlay = '.panel, .side-panel, .options, .player__sources, .pause-screen--visible, [data-focus-section="player-room-status"], [role="dialog"]';
  const panelOpen = () => Array.from(root.querySelectorAll(overlay)).some(el => el.getClientRects().length);
  const isVisible = osd => osd.classList.contains('osd--visible');
  const unlockedTimeline = osd => osd.querySelector('button.timeline:not(:disabled):not([aria-disabled="true"])');

  function mediaKey(keyCode) {
    for (const type of ['keydown', 'keyup']) {
      const event = new KeyboardEvent(type, { bubbles: true, cancelable: true });
      Object.defineProperty(event, 'keyCode', { value: keyCode });
      window.dispatchEvent(event);
    }
  }

  let state;
  let pointer = 0;
  let handledEnter = false;
  const focus = el => el.focus({ preventScroll: true });

  function active(s) {
    return s && s.osd.isConnected && isVisible(s.osd) && unlockedTimeline(s.osd) === s.timeline && !panelOpen();
  }

  function addControls(player, osd, timeline) {
    const group = document.createElement('div');
    group.className = 'tt-tv-transport';
    group.setAttribute('role', 'group');
    const s = { player, osd, timeline, group, buttons: [], video: null, visible: false };

    for (const keyCode of [rewind, playPause, forward]) {
      const button = document.createElement('button');
      button.type = 'button';
      button.tabIndex = -1;
      if (keyCode === playPause) {
        s.updatePlayPause = () => {
          const paused = s.video && s.video.paused;
          button.setAttribute('aria-label', paused ? ttText.web_play : ttText.web_pause);
          button.innerHTML = icon(paused ? play : pause);
        };
      } else {
        button.setAttribute('aria-label', keyCode === rewind ? ttText.web_backward : ttText.web_forward);
        button.innerHTML = icon(keyCode === rewind ? skip : '<g transform="translate(34 0) scale(-1 1)">' + skip + '</g>') +
          '<span aria-hidden="true">10</span>';
      }
      // Pointer clicks send one command and leave the server's remote focus alone.
      button.addEventListener('mousedown', event => event.preventDefault());
      button.addEventListener('click', event => {
        event.stopPropagation();
        if (active(s)) mediaKey(keyCode);
      });
      group.append(button);
      s.buttons.push(button);
    }
    osd.append(group);
    return s;
  }

  function trackVideo(s, video) {
    if (s.video) {
      s.video.removeEventListener('play', s.updatePlayPause);
      s.video.removeEventListener('pause', s.updatePlayPause);
    }
    s.video = video;
    if (video) {
      video.addEventListener('play', s.updatePlayPause);
      video.addEventListener('pause', s.updatePlayPause);
    }
    s.updatePlayPause();
  }

  function sync() {
    const osd = root.querySelector('.player .osd');
    const timeline = osd && unlockedTimeline(osd);
    if (state && (state.osd !== osd || state.timeline !== timeline)) {
      trackVideo(state, null);
      state.group.remove();
      state = null;
    }
    if (!timeline) return;
    if (!state) state = addControls(osd.closest('.player'), osd, timeline);
    const s = state;
    const video = s.player.querySelector('.player__video');
    if (s.video !== video || !s.buttons[1].firstChild) trackVideo(s, video);

    const blocked = panelOpen();
    const visible = isVisible(osd);
    if ((!visible || blocked) && s.group.contains(document.activeElement)) {
      if (blocked) document.activeElement.blur();
      else focus(timeline);
    }
    s.group.hidden = blocked;
    s.group.setAttribute('aria-hidden', String(!visible || blocked));
    if (visible && !s.visible && !blocked) {
      // PlayerPage activates its timeline after Vue flushes the visible OSD.
      Promise.resolve().then(() => {
        if (state === s && active(s) && document.activeElement === timeline &&
            document.documentElement.getAttribute('data-input') !== 'pointer') {
          focus(s.buttons[1]);
        }
      });
    }
    s.visible = visible;
  }

  function consume(event) {
    event.preventDefault();
    event.stopImmediatePropagation();
  }

  function keepOsd(s) {
    // Let PlayerPage reset its own OSD timer without switching the focus engine to pointer mode.
    s.player.dispatchEvent(new MouseEvent('mousemove', { screenX: --pointer }));
  }

  const directionCodes = { 37: 'ArrowLeft', 38: 'ArrowUp', 39: 'ArrowRight', 40: 'ArrowDown' };
  const isEnter = event => event.keyCode === 13 || event.key === 'Enter' || event.key === 'Accept';
  window.addEventListener('keydown', event => {
    const enter = isEnter(event);
    if (enter && !event.repeat) handledEnter = false;
    if (enter && handledEnter) {
      consume(event);
      return;
    }
    const s = state;
    if (!active(s)) return;
    const current = document.activeElement;
    const direction = directionCodes[event.keyCode] || event.key;
    const index = s.buttons.indexOf(current);
    if (index < 0) {
      if (current === s.timeline && direction === 'ArrowUp') {
        consume(event);
        document.dispatchEvent(new CustomEvent('cursorStateChange', { detail: { visibility: false } }));
        focus(s.buttons[1]);
        keepOsd(s);
      }
      return;
    }
    if (enter) {
      handledEnter = true;
      consume(event);
      if (!event.repeat) current.click();
    } else if (direction === 'ArrowUp') {
      // The server still owns the timeline section. Its Up edge leads to Back.
      focus(s.timeline);
    } else if (direction === 'ArrowDown') {
      consume(event);
      focus(s.timeline);
      keepOsd(s);
    } else if (direction === 'ArrowLeft' || direction === 'ArrowRight') {
      consume(event);
      const step = direction === 'ArrowLeft' ? -1 : 1;
      const next = s.buttons[index + step];
      if (next) focus(next);
      keepOsd(s);
    }
  }, true);
  window.addEventListener('keyup', event => {
    if (!isEnter(event) || !handledEnter) return;
    handledEnter = false;
    consume(event);
  }, true);
  window.addEventListener('blur', () => { handledEnter = false; });

  new MutationObserver(sync).observe(root, { subtree: true, childList: true, attributes: true, attributeFilter: ['class', 'disabled', 'aria-disabled'] });
  sync();
})();
