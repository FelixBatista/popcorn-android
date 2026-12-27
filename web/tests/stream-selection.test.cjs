const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const app = fs.readFileSync(path.join(__dirname, '../client/app.js'), 'utf8');
const quality = app.slice(app.indexOf('function streamQuality('), app.indexOf('function episodeControls('));
const selection = app.slice(app.indexOf('function streamFormat('), app.indexOf('function playbackName('));
const api = vm.runInNewContext(quality + selection + `
  ({ streamQuality, streamFormat, streamRank, rankedStreams, playbackChoices, normalizeLanguage,
    preferredAudioValue, streamDescription })
`, { preferences: {}, navigator: { languages: ['invalid-tag!', 'pt_BR'], language: 'en' } });

const supported = () => true;
const browser = type => !/hvc1|dtsc|mlpa|ec-3/.test(type);
const stream = (id, height, languages = [], extra = {}) => ({
  id, filename: 'Film.' + (height ? height + 'p.' : '') + 'x264.AAC.mp4',
  audioLanguages: languages, audioEvidence: languages.length ? 'structured' : 'unknown',
  ...extra
});
const ids = streams => Array.from(streams, s => s.id).join(',');
const rank = (streams, preferredAudio = 'pt-BR', originalLanguage = 'fr', canPlay = supported) =>
  api.rankedStreams(streams, { preferredAudio, originalLanguage, canPlay });

test('filename supplies resolution and container when the display label omits them', () => {
  const item = { filename: 'Film.1080p.x264.AAC.mp4', label: 'HD MKV' };
  const format = api.streamFormat(item);
  assert.equal(api.streamQuality(item), '1080');
  assert.equal(format.container, 'mp4');
  assert.equal(format.video, 'h264');
  assert.equal(format.audio, 'aac');
  assert.equal(api.streamFormat({ filename: 'Film.720p.HEVC.DTS.mkv', label: 'MP4' }).container, 'mkv');
  assert.equal(api.streamQuality({ label: 'Film 720p' }), '720');
});

test('formats distinguish supported, incompatible, and uncertain probes', () => {
  const good = stream('good', 1080);
  const unknown = { filename: 'Film.1080p.mp4' };
  const hevc = { filename: 'Film.1080p.HEVC.AAC.mp4' };
  const dts = { filename: 'Film.1080p.x264.DTS.mp4' };
  const mkv = { filename: 'Film.1080p.x264.AAC.mkv' };
  assert.ok(api.streamRank(good, browser) > api.streamRank(unknown, browser));
  assert.ok(api.streamRank(unknown, browser) > api.streamRank(hevc, browser));
  assert.ok(api.streamRank(unknown, browser) > api.streamRank(dts, browser));
  assert.ok(api.streamRank(good, browser) > api.streamRank(mkv, browser));
  assert.ok(api.streamRank(mkv, type => type.startsWith('video/matroska')) > 10);
  assert.ok(api.streamRank({ filename: 'Film.x264.10bit.AAC.mp4' }, supported) <= 10);
  assert.ok(api.streamRank(good, () => null) > 10);
  assert.ok(api.streamRank(good, () => null) < api.streamRank(good, supported));
  assert.ok(api.streamRank(good, () => { throw Error('unavailable'); }) > 10);
});

test('HD language groups follow preferred, English, original, then lower resolutions', () => {
  const items = [
    stream('pt480', 480, ['pt-BR']), stream('fr480', 480, ['fr']),
    stream('en1080', 1080, ['en']), stream('fr720', 720, ['fr']),
    stream('pt720', 720, ['pt-BR']), stream('en480', 480, ['en']),
    stream('unknown', 1080), stream('other', 2160, ['de'])
  ];
  assert.equal(ids(rank(items)), 'pt720,en1080,fr720,pt480,en480,fr480,unknown,other');
  assert.equal(ids(rank([stream('pt480', 480, ['pt-BR']), stream('en1080', 1080, ['en'])])), 'en1080,pt480');
});

test('regional exact matches precede the same language base and multiple audio is considered', () => {
  const items = [
    stream('pt-pt', 2160, ['pt-PT']), stream('pt-br', 720, ['pt_BR']),
    stream('multi', 1080, ['en', 'pt-BR']), stream('en', 2160, ['en'])
  ];
  assert.equal(ids(rank(items)), 'multi,pt-br,pt-pt,en');
  assert.equal(api.normalizeLanguage('pt_BR'), 'pt-BR');
  assert.equal(api.normalizeLanguage('und'), '');
  assert.equal(api.normalizeLanguage('English subtitles'), '');
  assert.equal(api.preferredAudioValue(), 'pt-BR');
});

test('announced matches precede ambiguous hints, and subtitles never count as audio', () => {
  const items = [
    stream('hint-pt', 2160, [], { languageHints: ['pt-BR'] }),
    stream('announced-en', 720, ['en']),
    stream('sub-pt', 1080, [], { subtitleLanguages: ['pt-BR'] }),
    stream('announced-pt', 720, ['pt-BR'], { languageHints: ['en'] }),
    stream('hint-en', 720, [], { languageHints: ['en'] }),
    stream('other', 1080, ['de'])
  ];
  assert.equal(ids(rank(items)), 'announced-pt,announced-en,hint-pt,hint-en,sub-pt,other');
  assert.match(api.streamDescription(items[0]), /Possível idioma/);
  assert.match(api.streamDescription(items[2]), /Áudio desconhecido/);
});

test('incompatible and zero-seed sources remain available as last resorts', () => {
  const items = [
    stream('bad', 2160, ['pt-BR'], { filename: 'Film.2160p.HEVC.AAC.mp4', seeds: 500 }),
    stream('zero', 2160, ['pt-BR'], { seeds: 0 }),
    stream('unknown-seeds', 720, ['en'], { seeds: -1 }),
    stream('positive', 480, [], { seeds: 2 })
  ];
  assert.equal(ids(rank(items, 'pt-BR', '', browser)), 'unknown-seeds,positive,zero,bad');
  const allZero = [stream('low', 360, [], { seeds: 0 }), stream('high', 720, [], { seeds: 0 })];
  assert.equal(ids(rank(allZero)), 'high,low');
});

test('unknown original is omitted and no language signals still favor height', () => {
  const items = [stream('360', 360, [], { seeds: 1000 }), stream('720', 720, [], { seeds: 1 }),
    stream('unknown', '', [], { seeds: 10000 })];
  assert.equal(ids(rank(items, 'pt-BR', '')), '720,360,unknown');
  assert.equal(ids(rank([stream('single', 360)])), 'single');
});

test('browser support precedes height within a language group, then format score and seeds', () => {
  const items = [
    stream('unsupported', 2160, ['pt-BR'], { filename: 'Film.2160p.HEVC.AAC.mp4' }),
    stream('uncertain', 2160, ['pt-BR'], { filename: 'Film.2160p' }),
    stream('mkv', 1080, ['pt-BR'], { filename: 'Film.1080p.x264.AAC.mkv', seeds: 100 }),
    stream('mp4', 1080, ['pt-BR'], { seeds: 1 })
  ];
  assert.equal(ids(rank(items, 'pt-BR', '', browser)), 'mp4,mkv,uncertain,unsupported');
});

test('server ordinals and legacy metadata give stable ties across permutations without mutation', () => {
  const items = [
    stream('a', 720, [], { selectionOrder: 2, seeds: 8 }),
    stream('b', 720, [], { selectionOrder: 1, seeds: 8 }),
    stream('c', 720, [], { selectionOrder: 0, seeds: 9 })
  ];
  const before = JSON.stringify(items);
  assert.equal(ids(rank(items)), 'c,b,a');
  assert.equal(ids(rank(items.slice().reverse())), 'c,b,a');
  assert.equal(JSON.stringify(items), before);
  const legacy = [
    stream('z', 720, [], { filename: 'Z.720p.mp4', label: 'z' }),
    stream('a', 720, [], { filename: 'A.720p.mp4', label: 'a' })
  ];
  assert.equal(ids(rank(legacy)), 'a,z');
  assert.equal(ids(rank(legacy.reverse())), 'a,z');
  const identical = [stream('first', 720), stream('second', 720)];
  assert.equal(ids(rank(identical)), 'first,second');
});

test('automatic fallbacks follow the ranking while manual resolution stays fixed', () => {
  const streams = [
    { id: 'a', filename: 'Film.1080p.mp4' }, { id: 'b', label: '720p' },
    { id: 'c', label: '1080p' }, { id: 'd', label: '1080p' }, { id: 'e', label: '1080p' },
    { id: 'f', label: 'Unknown' }
  ];
  assert.equal(ids(api.playbackChoices(streams, '1080')), 'a,c,d');
  assert.equal(ids(api.playbackChoices(streams, '720')), 'b');
  assert.equal(ids(api.playbackChoices(streams)), 'a,b,c');
  assert.equal(ids(api.playbackChoices([streams[5], { id: 'g' }])), 'f,g');
  assert.equal(api.playbackChoices(streams, '2160').length, 0);
  assert.equal(ids(api.playbackChoices([{ id: 'a', label: '720p' }, { id: 'a', label: '720p' },
    { id: 'b', label: '720p' }])), 'a,b');
});

function detailsHarness(preferredQuality = '') {
  const calls = [], writes = [], plays = [];
  function deferred() {
    let resolve;
    const promise = new Promise(done => { resolve = done; });
    return { promise, resolve };
  }
  const details = deferred(), streams = deferred();
  class Element {
    constructor(tag = '') { this.tag = tag; this.children = []; this.events = {}; this.dataset = {}; this.value = ''; }
    append(...children) { this.children.push(...children); }
    replaceChildren(...children) { this.children = children; if (this.tag === 'select') this.value = children[0]?.value || ''; }
    add(child) { this.children.push(child); }
    setAttribute() {}
    addEventListener(name, fn) { this.events[name] = fn; }
    removeEventListener(name) { delete this.events[name]; }
    emit(name) { this.events[name]?.(); }
    querySelector(selector) {
      if (selector === '.dialog-close') return close;
      return this.children.find(child => child.tag === selector);
    }
    scrollIntoView() {}
  }
  const close = new Element('button'), root = new Element('div'), dialog = new Element('dialog');
  dialog.open = true;
  const buttons = [];
  const context = {
    dialog, dialogContent: root, navigator: { languages: ['pt-BR'] },
    document: { createTextNode: text => ({ text }), createElement: () => ({ canPlayType: () => 'probably' }) },
    Option: function (text, value) { this.text = text; this.value = value; },
    history: { state: null }, AbortController, setTimeout, clearTimeout,
    typeName: { movie: 'Filme', series: 'Série' },
    el: tag => new Element(tag), icon: () => new Element('svg'),
    heading: () => new Element('h2'), favoriteButton: () => new Element('button'),
    safeImage: () => '', loadPoster() {}, messageBox: () => new Element('div'),
    writeStore: (key, value) => writes.push({ key, value }),
    createAbortController: () => new AbortController(),
    button(label, icon, cls, action, fn) {
      const node = new Element('button');
      node.dataset.action = action;
      node.append(new Element('span'));
      node.addEventListener('click', fn);
      buttons.push(node);
      return node;
    },
    apiPath: (url, params) => url + '?' + new URLSearchParams(params),
    request(url, options) {
      calls.push({ url, options });
      return url.startsWith('/api/details') ? details.promise : streams.promise;
    },
    playbackFailure: code => Object.assign(Error(code), { code }),
    capture: (title, episode, options) => plays.push({ title, episode, options })
  };
  const shared = `
    let preferences = {}, progress = {}, detailsController = null, optionsController = null, modalGeneration = 0;
    function beginModal() {
      modalGeneration++;
      if (optionsController) optionsController.abort();
      if (detailsController) { detailsController.abort(); detailsController = null; }
    }
    function startPlayback(title, episode, options) { beginModal(); capture(title, episode, options); }
  ` + app.slice(app.indexOf('function titleKey('), app.indexOf('function safeImage(')) + quality +
    app.slice(app.indexOf('function openDetails('), app.indexOf('function streamFormat(')) + selection + '\nopenDetails';
  const open = vm.runInNewContext(shared, context);
  function find(node, id) {
    if (node.id === id || node.tag === id) return node;
    for (const child of node.children || []) {
      const result = find(child, id);
      if (result) return result;
    }
  }
  open({ id: 'm', type: 'movie', title: 'Movie' }, null, false, preferredQuality);
  return { details, streams, calls, writes, plays, buttons, root, find: id => find(root, id) };
}
const flush = () => new Promise(resolve => setImmediate(resolve));
const sample = [stream('de', 1080, ['de']), stream('fr', 720, ['fr'])];
const fullTitle = { id: 'm', type: 'movie', title: 'Movie', originalLanguage: 'fr' };

test('early and late playback share the same ranking and original-language request', async () => {
  const early = detailsHarness();
  early.buttons.find(b => b.dataset.action === 'play').emit('click');
  const pending = early.plays[0].options.resolveSource(new AbortController().signal);
  early.streams.resolve({ streams: sample });
  early.details.resolve({ title: fullTitle });
  assert.equal(ids(await pending), 'fr,de');
  assert.equal(early.calls.filter(c => c.url.startsWith('/api/details')).length, 1);

  const late = detailsHarness();
  late.streams.resolve({ streams: sample });
  late.details.resolve({ title: fullTitle });
  await flush();
  late.buttons.find(b => b.dataset.action === 'play').emit('click');
  assert.equal(ids(late.plays[0].options.choices), 'fr,de');
});

test('audio preference reranks options while preserving a manual resolution and manual source', async () => {
  const h = detailsHarness();
  h.streams.resolve({ streams: [stream('pt', 720, ['pt-BR']), stream('en', 1080, ['en'])] });
  h.details.resolve({ title: fullTitle });
  await flush();
  const quality = h.find('quality-select'), audio = h.find('preferred-audio');
  quality.value = '720'; quality.emit('change');
  audio.value = 'en'; audio.emit('change');
  assert.equal(quality.value, '720');
  assert.equal(h.writes[0].key, 'preferences');
  assert.equal(h.writes[0].value.preferredAudio, 'en');
  assert.equal(h.buttons.filter(b => b.dataset.action === 'version').length, 0);
  const versions = h.find('details');
  versions.open = true; versions.emit('toggle');
  const manual = h.buttons.find(b => b.dataset.sourceId === 'en');
  manual.emit('click');
  assert.equal(ids(h.plays[0].options.choices), 'en');
});

test('an unavailable explicit resolution stays selected until the user chooses again', async () => {
  const h = detailsHarness('2160');
  h.streams.resolve({ streams: [stream('720', 720, ['en'])] });
  h.details.resolve({ title: fullTitle });
  await flush();
  const quality = h.find('quality-select');
  assert.equal(quality.value, '2160');
  h.buttons.find(b => b.dataset.action === 'play').emit('click');
  assert.equal(h.plays.length, 0);
  quality.value = '';
  quality.emit('change');
  h.buttons.find(b => b.dataset.action === 'play').emit('click');
  assert.equal(ids(h.plays[0].options.choices), '720');
});

test('version buttons are created only while the list is open', async () => {
  const h = detailsHarness();
  h.streams.resolve({ streams: sample });
  h.details.resolve({ title: fullTitle });
  await flush();
  const versions = h.find('details');
  const list = versions.children[1];
  assert.equal(list.children.length, 0);
  versions.open = true; versions.emit('toggle');
  assert.equal(list.children.length, 2);
  versions.open = false; versions.emit('toggle');
  assert.equal(list.children.length, 0);
});
