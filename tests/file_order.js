/* Run with node tests/file_order.js, or load after file-order.js in a browser. */
if (typeof window === 'undefined') {
  globalThis.window = globalThis;
  require('../app/src/main/assets/file-order.js');
}

(() => {
  const size = 300_000_000;
  const file = (fileIndex, name, metadata = {}) => ({fileIndex, name, size, ...metadata});
  const check = (description, files, from, expected) => {
    const actual = window.touchNextFile(files, from);
    if (actual !== expected) throw Error(`${description}: wanted ${expected}, got ${actual}`);
  };

  const production = [
    file(0, '1ACV03 «Starlight» [Amber]', {season: 1, episode: 7}),
    file(12, '1ACV13 «Nightwatch» [Amber]', {season: 1, episode: 12}),
    file(4, '1ACV04 «Daybreak» [Amber]', {season: 1, episode: 5}),
    file(13, '2ACV01 «Launch» [Amber]', {season: 1, episode: 13}),
    file(3, '1ACV03 «Starlight» [Copper]', {season: 1, episode: 7}),
    file(9, '2ACV02 Preview [Amber]')
  ];
  check('production order uses file indices and ignores the duplicate current episode', production, 0, 4);
  check('production order can cross seasons', production, 12, 13);
  check('missing episode stops playback', production, 4, null);
  check('end of the pack does not wrap or start a preview', production, 13, null);
  check('duplicate next episode is ambiguous', [...production, file(14, '1ACV04 «Daybreak» [Copper]')], 0, null);

  const numbered = [
    file(24, '16 - Passage'),
    file(20, '10 - Arrival'),
    file(21, '9 - Departure'),
    file(22, '10 - Sample', {size: 3_000_000}),
    file(23, '10 - Trailer'),
    file(25, 'Making a Voyage')
  ];
  check('bare episode numbering is numeric, independent of input order', numbered, 21, 20);
  check('bare numbering does not skip episodes', numbered, 20, null);
  check('shared title may precede the episode number', [file(1, 'Moon Garden 9'), file(2, 'Moon Garden 10 [Copper]')], 1, 2);
  check('different titles with adjacent numbers are unrelated', [file(1, 'Moon Garden 9'), file(2, 'Quiet Valley 10')], 1, null);
  check('unmarked file in a numbered pack does not become an episode', [...numbered, file(26, 'Quiet Valley')], 26, null);

  const unnumbered = [
    file(24, 'Quiet Valley [1080p]'),
    file(23, 'Trailer'),
    file(22, 'Moon Garden'),
    file(18, 'Amber Sky')
  ];
  check('unnumbered series follows server order and skips supplements', unnumbered, 24, 22);
  check('unnumbered series stops at the last file', unnumbered, 18, null);
  check('unnumbered series with a possible alternate encode is ambiguous', [...unnumbered, file(19, 'Quiet Valley [720p]')], 24, null);
  check('undersized unnumbered video makes the order uncertain', [...unnumbered, file(19, 'Deep Ocean', {size: 5_000})], 24, null);
  check('an unresolved numbered name disables unnumbered fallback', [...unnumbered, file(19, 'Deep Ocean 1234')], 24, null);
  check('partial numbering metadata disables unnumbered fallback', [...unnumbered, file(19, 'Deep Ocean', {season: 1})], 24, null);

  const canonical = [
    file(1, 'Tide', {season: 3, episode: 12}),
    file(2, 'Sunrise', {season: 4, episode: 1}),
    file(3, 'Promenade', {season: 4, episode: 2}),
    file(4, 'Bonus', {season: 3, episode: 13}),
    file(5, 'Overture', {season: 0, episode: 1})
  ];
  check('server episode metadata supports season changes', canonical, 1, 2);
  check('server episode metadata supports arbitrary episode titles', canonical, 2, 3);
  check('a gap within a season prevents advancing to another season', [...canonical, file(6, 'Passage', {season: 3, episode: 14})], 1, null);
  check('zero season is treated as special material', canonical, 5, null);
  check('duplicated file index is ambiguous', [...canonical, file(3, 'Sunset')], 2, null);

  const marked = [file(1, 'Cloud Orchard S03E09'), file(2, 'Cloud Orchard 3x10'), file(3, 'Cloud Orchard S03E11E12')];
  check('marked season and episode parsing', marked, 1, 2);
  check('combined episodes are ambiguous', marked, 2, null);
  check('combined markers stay ambiguous with server metadata', [file(1, 'Cloud Orchard S03E09', {season: 3, episode: 9}), file(2, 'Cloud Orchard S03E10-11', {season: 3, episode: 10})], 1, null);
  check('localized episode labels', [file(1, 'Прилив. Серия 9'), file(2, 'Прилив. Серия 10')], 1, 2);
  check('an invalid candidate does not become an episode', [file(1, '09'), file(2, '10', {size: 0})], 1, null);
  check('unknown file index', marked, 100, null);
  console.log('File ordering passed');
})();
