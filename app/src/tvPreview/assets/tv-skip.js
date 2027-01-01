// The storefront exposes the action only for a valid server-provided segment.
// Leave positioning, timing and session handling to its existing skip handler.
(() => {
  if (window.ttSkipSegments) return;

  const kinds = new Map([
    ['Skip intro', 'intro'], ['Пропустить заставку', 'intro'], ['跳过片头', 'intro'],
    ['Skip credits', 'credits'], ['Пропустить титры', 'credits'], ['跳过片尾', 'credits'],
  ]);
  const actions = 'button.player-skip, button.player-skip-action';
  const panels = '.panel, .side-panel, .options, .player__sources, .pause-screen--visible, [role="dialog"]';
  const roomOrLocked = '.room, .player__room-status, .timeline--locked, button.timeline:disabled, button.timeline[aria-disabled="true"]';
  const attempted = new Map();
  let enabled = { intro: false, credits: false };
  let route, video;
  let pending = false;

  const visible = element => element.getClientRects().length && getComputedStyle(element).visibility === 'visible';
  const kindOf = button => kinds.get(button.querySelector('.action-button__label')?.textContent.trim());

  function sync() {
    pending = false;
    const hash = location.hash;
    const player = /^#\/play\/(?!library\/room(?:[?#]|$))/.test(hash)
      ? document.querySelector('#app main.player') : null;
    const currentVideo = player?.querySelector('video.player__video');
    if (hash !== route || currentVideo !== video) {
      attempted.clear();
      route = hash;
      video = currentVideo;
    }
    if (!video || document.hidden || video.paused || video.ended || video.seeking || video.error ||
        video.readyState < 2 || player.querySelector(roomOrLocked) || player.querySelector('.timeline--scrubbing') ||
        Array.from(document.querySelectorAll(panels)).some(visible)) return;

    const buttons = Array.from(player.querySelectorAll(actions));
    const present = new Set(buttons.map(kindOf));
    for (const [kind, time] of attempted) {
      if (!present.has(kind) && video.currentTime !== time) attempted.delete(kind);
    }

    const button = buttons.find(button => {
      const kind = kindOf(button);
      return enabled[kind] && !attempted.has(kind) && visible(button) &&
        !button.disabled && button.getAttribute('aria-disabled') !== 'true' &&
        (!button.matches('.player-skip-action') || button.closest('.osd--visible'));
    });
    if (!button) return;
    attempted.set(kindOf(button), video.currentTime);
    button.click();
  }

  function schedule() {
    if (pending || (!enabled.intro && !enabled.credits && !attempted.size)) return;
    pending = true;
    setTimeout(sync, 0);
  }

  window.ttSkipSegments = (intro, credits) => {
    enabled = { intro: intro === true, credits: credits === true };
    schedule();
  };
  new MutationObserver(schedule).observe(document.documentElement, {
    subtree: true, childList: true, characterData: true, attributes: true,
    attributeFilter: ['class', 'style', 'hidden', 'disabled', 'aria-disabled'],
  });
  for (const event of ['timeupdate', 'playing', 'seeked', 'loadeddata']) {
    document.addEventListener(event, e => {
      if (e.target.matches?.('video.player__video')) schedule();
    }, true);
  }
  document.addEventListener('visibilitychange', schedule);
  window.addEventListener('hashchange', schedule);
  window.addEventListener('popstate', schedule);
})();
