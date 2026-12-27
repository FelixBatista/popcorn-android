const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const app = fs.readFileSync(path.join(__dirname, '../client/app.js'), 'utf8');
const slice = (a, b) => app.slice(app.indexOf(a), app.indexOf(b));
const flush = () => new Promise(resolve => setImmediate(resolve));
const namedError = name => Object.assign(new Error(name), { name });
function deferred() {
  let resolve, reject;
  const promise = new Promise((a, b) => { resolve = a; reject = b; });
  return { promise, resolve, reject };
}

function playerHarness(outcomes = [], options = {}) {
  const calls = [], marks = [], stops = [], timers = new Map(), progress = options.progress || {};
  let timerId = 0;
  class Element {
    constructor(tag, cls = '') {
      this.tagName = tag.toUpperCase();
      this.className = cls;
      this.children = [];
      this.attributes = {};
      this.listeners = {};
      this.hidden = false;
      this.currentTime = 0;
      this.duration = 100;
      this.paused = true;
      this.muted = false;
      this.volume = 1;
    }
    set src(value) {
      this.attributes.src = value;
      this.currentTime = 0;
      this.atSourceAssignment = {
        controls: this.controls, playsInline: this.playsInline,
        muted: this.muted, autoplay: this.autoplay
      };
    }
    get src() { return this.attributes.src; }
    append(...children) {
      children.forEach(child => { child.parentElement = this; this.children.push(child); });
    }
    replaceChildren(...children) { this.children = []; this.append(...children); }
    setAttribute(key, value) { this.attributes[key] = value; }
    getAttribute(key) { return this.attributes[key] || null; }
    removeAttribute(key) { delete this.attributes[key]; }
    querySelector(selector) {
      for (const child of this.children) {
        if (selector === '.' + child.className || selector.toUpperCase() === child.tagName) return child;
        const nested = child.querySelector(selector);
        if (nested) return nested;
      }
      return null;
    }
    addEventListener(type, fn) { (this.listeners[type] ||= []).push(fn); }
    emit(type) { (this.listeners[type] || []).forEach(fn => fn({ type, target: this })); }
    focus() {}
    play() {
      calls.push({ video: this, muted: this.muted, src: this.src });
      const outcome = outcomes.length ? outcomes.shift() : 'ok';
      if (typeof outcome === 'function') return outcome(this);
      if (outcome === 'throw-blocked') throw namedError('NotAllowedError');
      if (outcome === 'blocked') return Promise.reject(namedError('NotAllowedError'));
      if (outcome === 'unsupported') return Promise.reject(namedError('NotSupportedError'));
      if (outcome === 'abort') return Promise.reject(namedError('AbortError'));
      if (outcome === 'error') return Promise.reject(namedError('Error'));
      this.paused = false;
      return Promise.resolve();
    }
    nativePlay() { this.paused = false; this.emit('play'); this.emit('playing'); }
    nativePause() { this.paused = true; this.emit('pause'); }
  }
  const root = new Element('div');
  root.append(new Element('button', 'dialog-close'));
  const dialog = { open: true, classList: { remove() {} } };
  const context = {
    dialogContent: root, dialog, progress, Date,
    el: (tag, cls, text) => Object.assign(new Element(tag, cls), { textContent: text }),
    button: (label, _icon, cls, action, fn) => {
      const b = new Element('button', cls);
      Object.assign(b, { label, action });
      b.addEventListener('click', fn);
      return b;
    },
    episodeKey: () => 'key', normalizedTitle: x => x, writeStore() {},
    playbackName: x => x.title || x,
    playbackErrorMessage: x => x,
    stopPlayback: x => stops.push(x),
    setTimeout: fn => { const id = ++timerId; timers.set(id, fn); return id; },
    clearTimeout: id => timers.delete(id),
    performance: { mark: x => marks.push(x) }
  };
  const source = `let activeVideo = null, activeSession = 'session';` +
    slice('function markPlayback(', 'function openDirect(') +
    '\n({ mount: showPlayer, video: () => activeVideo, clear: () => { activeVideo = null; } })';
  const api = vm.runInNewContext(source, context);
  return { api, root, dialog, calls, marks, stops, timers, progress };
}

const title = { id: 't', title: 'Title' };
const mount = h => h.api.mount('/video', title, null);

test('starts with sound once, with native controls and inline attributes set before src', async () => {
  const h = playerHarness();
  const video = mount(h);
  assert.deepEqual(video.atSourceAssignment, {
    controls: true, playsInline: true, muted: false, autoplay: undefined
  });
  assert.equal(h.calls.length, 1);
  assert.equal(h.calls[0].muted, false);
  video.emit('loadedmetadata');
  video.emit('loadeddata');
  video.emit('canplay');
  video.emit('playing');
  video.emit('waiting');
  video.emit('canplay');
  video.emit('playing');
  await flush();
  assert.equal(h.calls.length, 1);
  assert.deepEqual(h.marks, ['popcorn-playback-first-frame', 'popcorn-playback-resumed']);
  assert.equal(h.root.querySelector('.player-audio-hint').hidden, true);
});

test('a blocked audible attempt retries once muted and leaves audio activation to a gesture', async () => {
  const h = playerHarness(['blocked', 'ok']);
  const video = mount(h);
  await flush();
  assert.equal(h.calls.length, 2);
  assert.deepEqual(h.calls.map(x => x.muted), [false, true]);
  assert.ok(h.calls.every(x => x.video === video && x.src === '/video'));
  video.emit('playing');
  const hint = h.root.querySelector('.player-audio-hint');
  assert.equal(hint.hidden, false);
  video.emit('volumechange');
  assert.equal(hint.hidden, false);
  assert.equal(video.muted, true);
  video.muted = false;
  video.emit('volumechange');
  assert.equal(hint.hidden, true);
  assert.equal(h.calls.length, 2);
});

test('a synchronous policy exception also uses the single muted fallback', async () => {
  const h = playerHarness(['throw-blocked', 'ok']);
  const video = mount(h);
  await flush();
  assert.deepEqual(h.calls.map(x => x.muted), [false, true]);
  assert.equal(video.muted, true);
});

test('two blocked attempts stop loading and wait for native controls without an overlay button', async () => {
  const h = playerHarness(['blocked', 'throw-blocked']);
  let formatFailures = 0;
  const video = h.api.mount('/video', title, null, false, null, () => formatFailures++);
  await flush();
  const box = h.root.querySelector('.player-message');
  assert.equal(h.calls.length, 2);
  assert.equal(h.root.querySelector('.player-loading').hidden, true);
  assert.equal(box.hidden, false);
  assert.match(box.children[0].textContent, /controle de reprodução/);
  assert.equal(box.querySelector('button'), null);
  assert.equal(h.stops.length, 0);
  assert.equal(formatFailures, 0);
  for (const event of ['loadedmetadata', 'loadeddata', 'canplay', 'waiting']) video.emit(event);
  video.nativePlay();
  assert.equal(box.hidden, true);
  assert.equal(h.root.querySelector('.player-audio-hint').hidden, false);
  assert.equal(h.calls.length, 2);
});

test('pause or native interaction invalidates a late policy rejection', async () => {
  for (const event of ['pause', 'pointerdown', 'touchstart', 'keydown']) {
    const pending = deferred();
    const h = playerHarness([() => pending.promise]);
    const video = mount(h);
    video.emit(event);
    pending.reject(namedError('NotAllowedError'));
    await flush();
    assert.equal(h.calls.length, 1, event);
    assert.equal(video.muted, false, event);
    assert.equal(h.root.querySelector('.player-message').hidden, true, event);
  }
});

test('a manual start before a delayed rejection is respected', async () => {
  const pending = deferred();
  const h = playerHarness([() => pending.promise]);
  const video = mount(h);
  video.paused = false;
  pending.reject(namedError('NotAllowedError'));
  await flush();
  video.emit('playing');
  assert.equal(h.calls.length, 1);
  assert.equal(video.muted, false);
  assert.equal(h.root.querySelector('.player-message').hidden, true);
});

test('closing or replacing a video discards late results from the previous element', async () => {
  for (const action of ['close', 'replace']) {
    const pending = deferred();
    const h = playerHarness([() => pending.promise, 'ok']);
    const old = mount(h);
    if (action === 'close') { h.dialog.open = false; h.api.clear(); }
    else h.api.mount('/new', title, null);
    pending.reject(namedError('NotAllowedError'));
    await flush();
    assert.equal(old.muted, false);
    assert.equal(h.calls.length, action === 'close' ? 1 : 2);
    assert.equal(h.root.querySelector('.player-message').hidden, true);
  }
});

test('unsupported formats and media errors use the format path once', async () => {
  const h = playerHarness(['unsupported']);
  let formatFailures = 0;
  const video = h.api.mount('/video', title, null, false, null, () => formatFailures++);
  await flush();
  video.error = { code: 4 };
  video.emit('error');
  assert.equal(formatFailures, 1);
  assert.equal(h.calls.length, 1);
  assert.equal(video.muted, false);
  const h2 = playerHarness();
  let decodeFailures = 0;
  const other = h2.api.mount('/video', title, null, false, null, () => decodeFailures++);
  other.error = { code: 3 };
  other.emit('error');
  other.emit('error');
  assert.equal(decodeFailures, 1);
});

test('cancelled play is quiet and unexpected failures offer a retry', async () => {
  const cancelled = playerHarness(['abort']);
  mount(cancelled);
  await flush();
  assert.equal(cancelled.calls.length, 1);
  assert.equal(cancelled.root.querySelector('.player-loading').hidden, true);
  assert.equal(cancelled.root.querySelector('.player-message').hidden, true);
  const failed = playerHarness(['error']);
  mount(failed);
  await flush();
  assert.equal(failed.calls.length, 1);
  assert.equal(failed.root.querySelector('.player-message').querySelector('button').action, 'retry');
});

test('interruption preserves the session, resumes position and marks the first frame once', async () => {
  const h = playerHarness();
  const video = mount(h);
  await flush();
  video.emit('loadedmetadata');
  video.emit('playing');
  video.currentTime = 23;
  video.emit('timeupdate');
  assert.equal(h.progress.key.position, 23);
  video.emit('waiting');
  video.error = { code: 2 };
  video.emit('error');
  const box = h.root.querySelector('.player-message');
  assert.equal(box.hidden, false);
  assert.equal(h.stops.length, 0);
  box.querySelector('button').emit('click');
  video.emit('loadedmetadata');
  assert.equal(video.currentTime, 23);
  video.emit('playing');
  assert.deepEqual(h.marks, ['popcorn-playback-first-frame', 'popcorn-playback-resumed']);
  assert.equal(h.calls.length, 2);
});

test('saved position is applied once metadata arrives and completed progress is cleared', () => {
  const h = playerHarness([], { progress: { key: { position: 15 } } });
  const video = mount(h);
  video.emit('loadedmetadata');
  assert.equal(video.currentTime, 15);
  video.currentTime = 99;
  video.ended = true;
  video.emit('ended');
  assert.equal(h.progress.key, undefined);
});
