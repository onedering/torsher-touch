// The storefront owns identified episodes, rooms, checkpoints and errors. Only
// fill its missing-series case, after it has handled a genuine end of media.
(() => {
  if (window.ttFileNextInstalled) return;
  window.ttFileNextInstalled = true;
  let pending;
  function cancel() {
    pending?.abort();
    pending = null;
  }
  for (const event of ['pagehide', 'hashchange', 'popstate', 'pointerdown', 'keydown'])
    window.addEventListener(event, cancel, true);
  for (const event of ['playing', 'seeking', 'emptied', 'error'])
    document.addEventListener(event, e => {
      if (e.target.matches?.('video.player__video')) cancel();
    }, true);

  const finished = video => video.isConnected && video.ended && !video.seeking && !video.error &&
    Number.isFinite(video.duration) && video.duration > 0 &&
    Math.abs(video.duration - video.currentTime) <= 2;

  async function advance(video) {
    if (pending || !finished(video)) return;
    const hash = location.hash;
    const [path, search] = hash.slice(1).split('?');
    const match = /^\/play\/([a-z0-9_-]{1,100})\/(\d+)$/i.exec(path);
    if (!match || ['library', 'addon'].includes(match[1])) return;
    const params = new URLSearchParams(search);
    const title = params.get('title');
    if (!/^tmdb:tv:\d+$/.test(title) || params.has('cycleId') ||
        (params.has('season') && Number(params.get('episode')) > 0)) return;

    const [, torrent, index] = match;
    const task = pending = new AbortController();
    const timeout = setTimeout(() => task.abort(), 6000);
    async function read(endpoint) {
      const result = await fetch(new URL('./api/' + endpoint, location.href), {
        credentials: 'same-origin', mode: 'same-origin', cache: 'no-store', signal: task.signal
      });
      if (!result.ok) throw Error('Unavailable');
      return result.json();
    }
    try {
      const profiles = await read('profiles');
      const profile = profiles.items.find(p => p.id === profiles.currentId);
      if (profiles.selected !== true || profile?.player?.autoNext !== true || task.signal.aborted) return;
      const release = await read('titles/' + encodeURIComponent(title) + '/files/' + torrent);
      if (release.status !== 'ready' || !Array.isArray(release.files)) return;
      const current = release.files.find(file => file.fileIndex === Number(index));
      if (!current || (current.season != null && current.episode > 0)) return;
      const next = window.touchNextFile(release.files, current.fileIndex);
      if (next == null || next === current.fileIndex) return;
      const file = release.files.find(item => item.fileIndex === next);
      if (!file || task.signal.aborted || pending !== task || location.hash !== hash || !finished(video)) return;
      // A partial HLS stream can report EOF before the full episode ends.
      const clock = video.closest('.player')?.querySelector('.osd__remaining')?.textContent;
      const time = clock?.match(/\d+(?::\d{2}){1,2}/);
      if (time && time[0].split(':').reduce((n, v) => n * 60 + Number(v), 0) > 2) return;

      const query = { title };
      if (Number.isSafeInteger(file.season) && file.season >= 0 && Number.isSafeInteger(file.episode) && file.episode > 0) {
        query.season = String(file.season);
        query.episode = String(file.episode);
      } else {
        // Unidentified files share a title-level progress row. Do not inherit its end position.
        query.start = '0';
      }
      const target = '/play/' + torrent + '/' + next;
      const router = document.getElementById('app')?.__vue_app__?.config.globalProperties.$router;
      if (router) await router.replace({ path: target, query });
      else location.replace('#' + target + '?' + new URLSearchParams(query));
    } catch {
      // A cancelled or failed lookup leaves the usual end screen available.
    } finally {
      clearTimeout(timeout);
      if (pending === task) pending = null;
    }
  }
  document.addEventListener('ended', event => {
    const video = event.target;
    if (video.matches?.('.player video.player__video')) queueMicrotask(() => advance(video));
  }, true);
})();
