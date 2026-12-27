// Use Torsher's media commands, including its seek coalescing and room rules.
(() => {
  if (window.ttPlayer) return;
  window.ttPlayer = true;
  const root = document.querySelector('#app');
  if (!root) return;
  const skip = '<path d="M10 10H3V3M3 10a14 14 0 1 1-1 12" fill="none" stroke="currentColor" stroke-width="2.7" stroke-linecap="round" stroke-linejoin="round"/>';
  const pause = '<path d="M8 5h6v24H8zm12 0h6v24h-6z"/>';
  const play = '<path d="M7 3v28l23-14z"/>';
  const icon = path => '<svg aria-hidden="true" viewBox="-1 -1 36 36" fill="currentColor">'+path+'</svg>';
  function mediaKey(keyCode) {
    for (const type of ['keydown','keyup']) {
      const e = new KeyboardEvent(type,{bubbles:true,cancelable:true});
      Object.defineProperty(e,'keyCode',{value:keyCode});
      window.dispatchEvent(e);
    }
  }
  const players = new WeakSet();
  const overlays = '.panel, .side-panel, .options, .player__sources, .player__room-status, [role="dialog"]';
  const blocked = () => Array.from(root.querySelectorAll(overlays)).some(el => el.getClientRects().length);
  const onControl = target => target.closest('button,a,input,select,textarea,[role="button"],[role="slider"],[data-focusable]');
  const stopBubble = event => event.stopPropagation();
  window.ttPlayerCanAdjust = (x,y) => {
    const target = document.elementFromPoint(x,y);
    const player = target?.closest('.player');
    return !!player?.querySelector('.osd button.timeline') && !blocked() && !onControl(target)
      && !target.closest('.osd__buttons,.timeline,.tt-transport');
  };
  // HLS can expose only a segment's duration. The OSD clock describes the entire title.
  function timelineDuration(player) {
    const clock = selector => {
      const match = player.querySelector(selector)?.textContent.match(/\d+(?::\d{2}){1,2}/);
      return match ? match[0].split(':').reduce((n,v) => n*60 + Number(v),0) : NaN;
    };
    const total = clock('.osd__time') + clock('.osd__remaining');
    const duration = player.querySelector('.player__video')?.duration;
    if (total > 0 && !(Math.abs(total-duration) < 2)) return total;
    return Number.isFinite(duration) && duration > 0 ? duration : 0;
  }
  function timeLabel(duration, fraction) {
    if (!duration) return Math.round(100*fraction)+'%';
    const seconds = Math.floor(duration*fraction), minutes = Math.floor(seconds/60);
    const two = n => String(n).padStart(2,'0');
    return (minutes >= 60 ? Math.floor(minutes/60)+':'+two(minutes%60) : minutes)+':'+two(seconds%60);
  }

  // Preview locally. A single coordinate click lets PlayerTimeline perform the real seek,
  // including room permissions, source timestamps, and resume checkpoints.
  function bindTimeline(player, clearTap, keepVisible) {
    let drag = null, suppressUntil = 0, commit = null;
    const valid = bar => bar.isConnected && !bar.disabled && bar.getAttribute('aria-disabled') !== 'true' && !blocked() && !document.hidden &&
      bar.closest('.osd--visible') && !bar.closest('.timeline--locked,.tt-pip') &&
      player.querySelector('button.timeline') === bar;
    function preview(x) {
      const {bar, bounds, duration} = drag;
      const fraction = Math.max(0,Math.min(1,(x-bounds.left)/bounds.width));
      bar.style.setProperty('--tt-position',fraction*100+'%');
      bar.style.setProperty('--tt-progress',fraction);
      bar.dataset.ttSeek = timeLabel(duration,fraction);
    }
    function finish(event) {
      if (!drag || (event?.pointerId != null && event.pointerId !== drag.id)) return;
      const {bar, id, bounds, timer} = drag;
      drag = null;
      suppressUntil = performance.now() + 600;
      clearInterval(timer);
      window.removeEventListener('blur',cancel);
      window.removeEventListener('resize',cancel);
      document.removeEventListener('visibilitychange',cancel);
      if (bar.hasPointerCapture(id)) bar.releasePointerCapture(id);
      delete bar.dataset.ttSeek;
      bar.style.removeProperty('--tt-position');
      bar.style.removeProperty('--tt-progress');
      if (event?.type !== 'pointerup' || !valid(bar)) return;
      commit = new MouseEvent('click', {
        bubbles:true, cancelable:true, detail:1, view:window,
        clientX:Math.max(bounds.left, Math.min(bounds.right,event.clientX)),
        clientY:bounds.top+bounds.height/2,
      });
      bar.dispatchEvent(commit);
      commit = null;
    }
    const cancel = () => finish();
    player.addEventListener('pointerdown', event => {
      if (drag) { cancel(); return; }
      suppressUntil = 0;
      const bar = event.target.closest('button.timeline');
      if (!bar || event.button !== 0 || !event.isPrimary || !valid(bar)) return;
      const bounds = bar.getBoundingClientRect();
      if (!bounds.width) return;
      clearTap();
      if (event.isTrusted) {
        try { bar.setPointerCapture(event.pointerId); }
        catch { return; } // The platform has already cancelled this pointer.
      }
      event.preventDefault();
      const timer = setInterval(() => valid(bar) ? keepVisible() : cancel(), 1000);
      drag = {bar,id:event.pointerId,bounds,duration:timelineDuration(player),timer};
      window.addEventListener('blur',cancel);
      window.addEventListener('resize',cancel);
      document.addEventListener('visibilitychange',cancel);
      keepVisible();
      preview(event.clientX);
    },true);
    player.addEventListener('pointermove',event => {
      if (drag && drag.id === event.pointerId) preview(event.clientX);
    },true);
    for (const type of ['pointerup','pointercancel','lostpointercapture'])
      player.addEventListener(type,finish,true);
    // Android WebView may send a second click with detail=0 at the tap coordinates.
    // Keyboard activation also has detail=0, but no pointer coordinates.
    player.addEventListener('click',event => {
      if (event === commit || performance.now() >= suppressUntil || !event.target.closest('button.timeline')) return;
      if (!event.detail && !event.clientX && !event.clientY) return;
      suppressUntil = 0;
      event.stopImmediatePropagation();
      event.preventDefault();
    },true);
  }
  function bindGestures(player) {
    if (players.has(player)) return;
    players.add(player);
    let tap = null, pointer = 0;
    const clear = () => { if (tap) clearTimeout(tap.timer); tap = null; };
    const keepVisible = () => player.dispatchEvent(new MouseEvent('mousemove',{bubbles:true,screenX:++pointer}));
    bindTimeline(player, clear, keepVisible);
    // The WebView synthesizes a mouse move before a touch click. Let only the
    // completed tap reveal controls. Preserve pointer navigation with a mouse.
    player.addEventListener('mousemove', event => {
      if (event.sourceCapabilities?.firesTouchEvents && !onControl(event.target) && !blocked())
        event.stopImmediatePropagation();
    }, true);
    player.addEventListener('pointercancel', clear);
    player.addEventListener('click', event => {
      const osd = player.querySelector('.osd');
      // Vue closes the panel synchronously. Keep this same click from reaching
      // PlayerPage.onPointer after it has already cleared its panel state.
      const panel = event.target.closest(overlays);
      if (panel && player.contains(panel)) {
        clear();
        panel.addEventListener('click', stopBubble);
        return;
      }
      if (!osd?.querySelector('button.timeline') || onControl(event.target)) {
        clear();
        return;
      }
      event.stopImmediatePropagation();
      event.preventDefault();
      if (blocked()) { clear(); return; }
      const bounds = player.getBoundingClientRect();
      const fraction = (event.clientX - bounds.left) / Math.max(1,bounds.width);
      const side = fraction < 0.4 ? -1 : fraction > 0.6 ? 1 : 0;
      const visible = osd.classList.contains('osd--visible');
      const active = () => osd.isConnected && !document.hidden && !blocked() &&
        osd.querySelector('button.timeline') && root.querySelector('.player .osd') === osd;
      const toggleControls = () => {
        clear();
        if (!active() || visible !== osd.classList.contains('osd--visible')) return;
        // Torsher binds Back to hide only while the live OSD is visible.
        if (visible) mediaKey(461);
        else keepVisible();
      };
      if (side && tap?.side === side && tap.osd === osd &&
          Math.hypot(event.clientX-tap.x,event.clientY-tap.y) < 96) {
        clear();
        if (active()) mediaKey(side < 0 ? 227 : 228);
        return;
      }
      clear();
      if (!side) return toggleControls();
      tap = {side, osd, x:event.clientX, y:event.clientY, timer:setTimeout(toggleControls,280)};
    },true);
  }
  function bind() {
    const osd = root.querySelector('.player .osd');
    if (!osd) return;
    bindGestures(osd.closest('.player'));
    if (window.torsherBridge && !osd.querySelector('.tt-player-menu')) {
      const menu = document.createElement('button');
      menu.className='tt-player-menu';
      menu.type='button';
      menu.textContent='•••';
      menu.setAttribute('aria-label',ttText.touch_menu);
      menu.onclick=event=>{
        event.stopPropagation();
        window.torsherBridge.postMessage(JSON.stringify({type:'touch.menu'}));
      };
      osd.append(menu);
    }
    const existing = osd.querySelector('.tt-transport');
    if (!osd.querySelector('button.timeline')) {
      if (existing) { existing.dispose?.(); existing.remove(); }
      return;
    }
    if (existing) return;
    const group = document.createElement('div');
    group.className = 'tt-transport';
    const video = root.querySelector('.player__video');
    for (const keyCode of [227,179,228]) {
      const button = document.createElement('button');
      button.type = 'button';
      if (keyCode === 179) {
        const update = () => {
          const paused = video && video.paused;
          button.setAttribute('aria-label',paused?ttText.web_play:ttText.web_pause);
          button.innerHTML = icon(paused?play:pause);
        };
        update();
        if (video) {
          video.addEventListener('play',update);
          video.addEventListener('pause',update);
          group.dispose = () => {
            video.removeEventListener('play',update);
            video.removeEventListener('pause',update);
          };
        }
      } else {
        const forward = keyCode===228;
        button.setAttribute('aria-label',forward?ttText.web_forward:ttText.web_backward);
        button.innerHTML = icon(forward?'<g transform="translate(34 0) scale(-1 1)">'+skip+'</g>':skip)+'<span>10</span>';
      }
      button.onclick = event => {
        event.stopPropagation();
        if (!osd.classList.contains('osd--visible')) return;
        mediaKey(keyCode);
      };
      group.append(button);
    }
    osd.append(group);
  }
  let previous;
  const sync = () => {
    if (previous && !previous.isConnected) { previous.dispose?.(); previous=null; }
    bind();
    previous = root.querySelector('.tt-transport');
  };
  new MutationObserver(sync).observe(root,{childList:true,subtree:true});
  sync();
})();
