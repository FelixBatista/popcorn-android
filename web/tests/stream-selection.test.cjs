const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const app = fs.readFileSync(path.join(__dirname, '../client/app.js'), 'utf8');
const quality = app.slice(app.indexOf('function streamQuality('), app.indexOf('function episodeControls('));
const ranking = app.slice(app.indexOf('// An unknown count ranks'), app.indexOf('function audioAvailability('));
const selection = app.slice(app.indexOf('function streamFormat('), app.indexOf('function playbackName('));
const api = vm.runInNewContext(quality + ranking + selection + `
  ({ streamQuality, streamFormat, streamRank, playbackChoices, normalizeLanguage,
    preferredAudioValue, streamDescription, rankVersionSources, seedCount })
`, { preferences: {}, navigator: { languages: ['invalid-tag!', 'pt_BR'], language: 'en' } });

const supported = () => true;
const browser = type => !/hvc1|dtsc|mlpa|ec-3/.test(type);
const stream = (id, height, languages = [], extra = {}) => ({
  id, filename: 'Film.' + (height ? height + 'p.' : '') + 'x264.AAC.mp4',
  seeds: 64,
  audioLanguages: languages, audioEvidence: languages.length ? 'structured' : 'unknown',
  ...extra
});
const ids = streams => Array.from(streams, s => s.id).join(',');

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

test('automatic fallbacks follow the ranking while manual resolution stays fixed', () => {
  const streams = [
    { id: 'a', filename: 'Film.1080p.mp4', seeds: 90 }, { id: 'b', label: '720p', seeds: 70 },
    { id: 'c', label: '1080p', seeds: 60 }, { id: 'd', label: '1080p', seeds: 50 },
    { id: 'e', label: '1080p', seeds: 40 }, { id: 'f', label: 'Unknown' }
  ];
  assert.equal(ids(api.playbackChoices(streams, '1080')), 'a,c,d');
  assert.equal(ids(api.playbackChoices(streams, '720')), 'b');
  assert.equal(ids(api.playbackChoices(streams)), 'a,b,c');
  assert.equal(ids(api.playbackChoices([streams[2], streams[1], streams[0]])), 'c,b,a');
  assert.equal(ids(api.playbackChoices([streams[5], { id: 'g' }])), '');
  assert.equal(api.playbackChoices(streams, '2160').length, 0);
  assert.equal(ids(api.playbackChoices([{ id: 'a', label: '720p', seeds: 20 }, { id: 'a', label: '720p', seeds: 20 },
    { id: 'b', label: '720p', seeds: 20 }])), 'a,b');
});

test('all versions sort by seed count globally, with language used only to break ties', () => {
  const options = [
    stream('low-pt', 2160, ['pt-BR'], { seeds: 2 }),
    stream('unknown', 1080, ['pt-BR'], { seeds: null }),
    stream('high-en', 720, ['en'], { seeds: 913 }),
    stream('medium', 1080, ['fr'], { seeds: 298 }),
    stream('zero', 1080, ['pt-BR'], { seeds: 0 }),
    stream('high-pt', 360, ['pt-BR'], { seeds: 913 }),
    stream('other', 1080, [], { seeds: 98 }),
    stream('ten', 1080, [], { seeds: 10 })
  ];
  assert.equal(ids(api.rankVersionSources(options, 'fr')),
    'high-pt,high-en,medium,other,ten,low-pt,zero,unknown');
  assert.equal(ids(api.playbackChoices(options)), 'high-en,medium,high-pt');
  assert.equal(ids(api.playbackChoices(options, '1080')), 'medium,other');
  assert.match(api.streamDescription(options[0]), /^2 seeders · fora da seleção automática/);
  assert.match(api.streamDescription(options[1]), /^Seeders desconhecidos · fora da seleção automática/);
});

function detailsHarness(preferredQuality = '', decide = null) {
  const calls = [], writes = [], plays = [], decisions = [], warnings = [];
  function deferred() {
    let resolve;
    const promise = new Promise(done => { resolve = done; });
    return { promise, resolve };
  }
  const details = deferred(), streams = deferred();
  class Element {
    constructor(tag = '') {
      this.tag = tag; this.children = []; this.events = {}; this.dataset = {}; this.value = '';
      this.classes = new Set(); this.attributes = {};
      this.classList = { toggle: (name, enabled) => enabled ? this.classes.add(name) : this.classes.delete(name) };
    }
    append(...children) { this.children.push(...children); }
    replaceChildren(...children) { this.children = children; if (this.tag === 'select') this.value = children[0]?.value || ''; }
    add(child) { this.children.push(child); }
    setAttribute(name, value) { this.attributes[name] = value; }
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
    adaptiveDecision: async (streams, original, height, signal) => {
      decisions.push({ streams, original, height, signal });
      if (decide) return decide(streams, original, height, signal);
      const compatible = streams.filter(s => !height || Number(api.streamQuality(s)) === height);
      const ordered = compatible.filter(s => api.seedCount(s) >= 20).sort((a, b) => {
        const lang = s => s.audioLanguages?.includes(context.testPreferred || original) ? 0 : 1;
        return Number(api.streamQuality(b)) - Number(api.streamQuality(a)) || lang(a) - lang(b) || api.seedCount(b) - api.seedCount(a);
      });
      return { ceiling: 1080, warningCeiling: 1080, height: Number(api.streamQuality(ordered[0] || {})) || null,
        sourceId: ordered[0]?.id || null, orderedIds: ordered.map(s => s.id),
        compatibleIds: compatible.map(s => s.id), confidence: 'high' };
    },
    adaptiveProfile: (original, height) => ({ original, height, preferred: context.testPreferred }),
    openExplanation() {},
    openResolutionWarning: (...args) => warnings.push(args),
    playbackFailure: code => Object.assign(Error(code), { code }),
    capture: (title, episode, options) => plays.push({ title, episode, options })
  };
  const helpers = app.slice(app.indexOf('function heightLabel('), app.indexOf('function adaptiveProfile(')) +
    app.slice(app.indexOf('function decisionStreams('), app.indexOf('function openAdaptiveDialog('));
  const shared = `
    const adaptiveHeights = [360, 480, 720, 1080, 1440, 2160, 4320];
    let adaptiveDetailRefresh = null, adaptiveExplanationUpdate = null;
    let preferences = {}, progress = {}, detailsController = null, optionsController = null, modalGeneration = 0;
    function beginModal() {
      modalGeneration++;
      if (optionsController) optionsController.abort();
      if (detailsController) { detailsController.abort(); detailsController = null; }
    }
    function startPlayback(title, episode, options) { beginModal(); capture(title, episode, options); }
  ` + helpers + app.slice(app.indexOf('function titleKey('), app.indexOf('function safeImage(')) + quality +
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
  return { details, streams, calls, writes, plays, buttons, decisions, warnings, root, context, find: id => find(root, id) };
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
  assert.equal(ids(await pending), 'de,fr');
  assert.equal(early.calls.filter(c => c.url.startsWith('/api/details')).length, 1);

  const late = detailsHarness();
  late.streams.resolve({ streams: sample });
  late.details.resolve({ title: fullTitle });
  await flush();
  late.buttons.find(b => b.dataset.action === 'play').emit('click');
  assert.equal(ids(await late.plays[0].options.resolveSource(new AbortController().signal)), 'de,fr');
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
  assert.equal(h.writes.at(-1).key, 'preferences');
  assert.equal(h.writes.at(-1).value.preferredAudio, 'en');
  assert.equal(h.writes[0].value.titleHeights['movie:m'], 720);
  assert.equal(h.buttons.filter(b => b.dataset.action === 'version').length, 0);
  const versions = h.find('details');
  versions.open = true; versions.emit('toggle');
  const manual = h.buttons.find(b => b.dataset.sourceId === 'en');
  manual.emit('click');
  assert.equal(ids(await h.plays[0].options.resolveSource(new AbortController().signal)), 'en');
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
  assert.equal(ids(await h.plays[0].options.resolveSource(new AbortController().signal)), '720');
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

test('the full versions list is seed-sorted even after a manual resolution or a failed decision', async () => {
  const h = detailsHarness('', async () => { throw Error('offline'); });
  h.streams.resolve({ streams: [
    stream('low', 720, ['pt-BR'], { seeds: 2 }),
    stream('top', 1080, ['en'], { seeds: 913 }),
    stream('middle', 720, ['fr'], { seeds: 298 }),
    stream('unknown', 1080, [], { seeds: null })
  ] });
  h.details.resolve({ title: fullTitle });
  await flush();
  const versions = h.find('details'), list = versions.children[1];
  versions.open = true; versions.emit('toggle');
  assert.equal(Array.from(list.children, n => n.dataset.sourceId).join(','), 'top,middle,low,unknown');
  const quality = h.find('quality-select');
  quality.value = '720'; quality.emit('change');
  await flush();
  assert.equal(Array.from(list.children, n => n.dataset.sourceId).join(','), 'top,middle,low,unknown');
});

test('automatic rejects low or unknown counts even if returned by the server, but an explicit version may be opened', async () => {
  const decide = async streams => ({
    ceiling: 1080, warningCeiling: 1080, height: null, sourceId: null,
    orderedIds: streams.map(s => s.id), compatibleIds: streams.map(s => s.id), confidence: 'unknown'
  });
  const streams = [stream('low', 720, [], { seeds: 2 }), stream('unknown', 1080, [], { seeds: null })];
  const h = detailsHarness('', decide);
  h.streams.resolve({ streams });
  h.details.resolve({ title: fullTitle });
  await flush();
  h.buttons.find(b => b.dataset.action === 'play').emit('click');
  await assert.rejects(h.plays[0].options.resolveSource(new AbortController().signal), error => error.code === 'unavailable');
  const manual = detailsHarness('', decide);
  manual.streams.resolve({ streams });
  manual.details.resolve({ title: fullTitle });
  await flush();
  const versions = manual.find('details');
  versions.open = true; versions.emit('toggle');
  manual.buttons.find(b => b.dataset.sourceId === 'low').emit('click');
  assert.equal(ids(await manual.plays[0].options.resolveSource(new AbortController().signal)), 'low');
});

test('only a manual selection above a known limit shows the warning icon', async () => {
  const decide = async streams => ({
    ceiling: 720, warningCeiling: 1080, height: 720, sourceId: streams[0].id,
    orderedIds: streams.map(s => s.id), compatibleIds: streams.map(s => s.id)
  });
  const h = detailsHarness('', decide);
  h.streams.resolve({ streams: [stream('720', 720), stream('1080', 1080), stream('4k', 2160)] });
  h.details.resolve({ title: fullTitle });
  await flush();
  const info = h.buttons.find(b => b.dataset.action === 'resolution-info');
  const quality = h.find('quality-select');
  assert.equal(info.classes.has('warning'), false);
  quality.value = '1080'; quality.emit('change');
  await flush();
  assert.equal(info.classes.has('warning'), false);
  quality.value = '2160'; quality.emit('change');
  await flush();
  assert.equal(info.classes.has('warning'), true);
  assert.equal(info.attributes['aria-label'], 'Aviso sobre a resolução escolhida');
  info.emit('click');
  assert.equal(h.warnings[0][0], 2160);
  assert.equal(h.warnings[0][1], 1080);
  quality.value = ''; quality.emit('change');
  await flush();
  assert.equal(info.classes.has('warning'), false);
});

test('a known zero ceiling warns on a manual choice', async () => {
  const h = detailsHarness('1080', async streams => ({
    ceiling: 0, warningCeiling: 0, height: null, sourceId: null,
    orderedIds: [], compatibleIds: streams.map(s => s.id)
  }));
  h.streams.resolve({ streams: [stream('1080', 1080)] });
  h.details.resolve({ title: fullTitle });
  await flush();
  const info = h.buttons.find(b => b.dataset.action === 'resolution-info');
  assert.equal(info.classes.has('warning'), true);
  info.emit('click');
  assert.equal(h.warnings[0][1], 0);
});
