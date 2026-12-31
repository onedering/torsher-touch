(() => {
  const supplementary = /(?:^|[^\p{L}\p{N}])(?:samples?|trailers?|teasers?|previews?|bonus(?:es)?|extras?|featurettes?|specials|interviews?|promos?|recaps?|making[ ._-]+of|deleted[ ._-]+scenes|behind[ ._-]+the[ ._-]+scenes|audio[ ._-]+commentary|бонус\p{L}*|трейлер\p{L}*|тизер\p{L}*|сэмпл\p{L}*|дополнения)(?=$|[^\p{L}\p{N}])/iu;
  const explicitEpisode = /(?:^|[^\p{L}\p{N}])(?:s(\d{1,2})[ ._-]*e(\d{1,3})|(\d{1,2})x(\d{1,3})|(\d{1,2})acv(\d{2,3}))(?=$|[^\p{L}\p{N}]|e\d)/giu;
  const namedEpisode = /(?:^|[^\p{L}\p{N}])(?:ep(?:isode)?|серия)[ ._-]*(\d{1,3})(?=$|[^\p{L}\p{N}])/giu;
  const combinedEpisodes = /^(?:[ ._]*(?:e\d|x\d)|[ ._]*[-–—+&][ ._]*(?:e(?:p)?[ ._-]*)?\d{1,3}(?=$|[^\p{L}\p{N}]))/iu;
  const normalize = value => value.toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
  const positiveInteger = value => Number.isSafeInteger(value) && value > 0;

  function identifyEpisode(file) {
    const {fileIndex, name, size} = file;
    if (typeof name !== 'string' || (typeof size === 'number' && size <= 0) || supplementary.test(name)) return null;

    const markers = [...name.matchAll(explicitEpisode)];
    const named = [...name.matchAll(namedEpisode)];
    if (markers.length > 1 || named.length > 1) return null;
    if ([...markers, ...named].some(marker => combinedEpisodes.test(name.slice(marker.index + marker[0].length)))) return null;

    const marker = markers[0];
    if (marker?.[5]) {
      // Production order can differ from the season and episode assigned by the server.
      return {fileIndex, season: Number(marker[5]), episode: Number(marker[6]), series: normalize(name.slice(0, marker.index)), scheme: 'production'};
    }
    if (file.season === 0 || file.episode === 0) return null;
    const serverSeason = positiveInteger(file.season) ? file.season : null;
    if (positiveInteger(file.episode)) {
      return {fileIndex, season: serverSeason, episode: file.episode, series: '', scheme: 'metadata'};
    }
    if (marker) {
      return {fileIndex, season: Number(marker[1] || marker[3]), episode: Number(marker[2] || marker[4]), series: normalize(name.slice(0, marker.index)), scheme: 'explicit'};
    }
    if (named.length) {
      return {fileIndex, season: serverSeason, episode: Number(named[0][1]), series: normalize(name.slice(0, named[0].index)), scheme: 'named'};
    }

    const leading = /^\s*(\d{1,3})(?=$|[^\p{L}\p{N}])/u.exec(name);
    const titled = /^(.*?)[ ._–—-]+(\d{1,3})(?=$|\s*\[|\s+[–—-]\s+\p{L})/u.exec(name);
    const number = leading || titled;
    if (!number || combinedEpisodes.test(name.slice(number[0].length))) return null;
    return {
      fileIndex, season: serverSeason, episode: Number(leading ? number[1] : number[2]),
      series: leading ? '' : normalize(number[1]), scheme: 'plain'
    };
  }

  // The caller has verified a series. Preserve the server's file order for unnumbered titles.
  function followingUnnumberedFile(files, fileIndex) {
    const regular = files.filter(file => !supplementary.test(file?.name));
    const names = new Set();
    const indices = new Set();
    for (const file of regular) {
      if (!file || typeof file.name !== 'string' || !Number.isSafeInteger(file.size) || file.size < 5 * 1024 * 1024 ||
          !Number.isSafeInteger(file.fileIndex) || file.fileIndex < 0 || file.episode != null || file.season != null) return null;
      const name = normalize(file.name.replace(/(?:\s*\[[^\[\]]*\])+\s*$/u, ''));
      if (!name || /\p{N}/u.test(name) || names.has(name) || indices.has(file.fileIndex)) return null;
      names.add(name);
      indices.add(file.fileIndex);
    }
    const position = regular.findIndex(file => file.fileIndex === fileIndex);
    return position >= 0 ? regular[position + 1]?.fileIndex ?? null : null;
  }

  window.touchNextFile = (files, fileIndex) => {
    if (!Array.isArray(files) || !Number.isSafeInteger(fileIndex) || fileIndex < 0) return null;
    const counts = new Map();
    const episodes = files.map(file => {
      const index = file?.fileIndex;
      if (!Number.isSafeInteger(index) || index < 0) return null;
      counts.set(index, (counts.get(index) || 0) + 1);
      return identifyEpisode(file);
    }).filter(episode => episode && positiveInteger(episode.episode) && episode.season !== 0);

    if (!episodes.length) {
      const next = followingUnnumberedFile(files, fileIndex);
      return counts.get(fileIndex) === 1 && counts.get(next) === 1 ? next : null;
    }
    const current = episodes.find(episode => episode.fileIndex === fileIndex);
    if (!current || counts.get(fileIndex) !== 1) return null;
    const series = episodes.filter(episode => episode.scheme === current.scheme && episode.series === current.series);
    const remaining = series.filter(episode => episode.season === current.season && episode.episode > current.episode);
    let next = remaining.filter(episode => episode.episode === current.episode + 1);
    if (!remaining.length && current.season !== null) {
      next = series.filter(episode => episode.season === current.season + 1 && episode.episode === 1);
    }
    return next.length === 1 && counts.get(next[0].fileIndex) === 1 ? next[0].fileIndex : null;
  };
})();
