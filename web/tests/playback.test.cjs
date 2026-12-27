const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { webcrypto } = require('node:crypto');

const app = fs.readFileSync(path.join(__dirname, '../client/app.js'), 'utf8');
const slice = (a, b) => app.slice(app.indexOf(a), app.indexOf(b));
const flush = () => new Promise(resolve => setImmediate(resolve));
function deferred() {
  let resolve, reject;
  const promise = new Promise((a, b) => { resolve = a; reject = b; });
  return { promise, resolve, reject };
}

function harness(handle) {
  let clock = 0, serial = 0;
  const timers = new Map(), calls = [], views = [], mounts = [], errors = [];
  const dialog = { open: true };
  const history = {
    state: { popcornTitle: { id: 'title' } }, pushes: 0, backs: 0,
    pushState(state) { this.state = state; this.pushes++; },
    back() { this.backs++; }
  };
  const setTimer = (fn, delay, repeat = false) => {
    const id = ++serial;
    timers.set(id, { fn, at: clock + delay, delay, repeat });
    return id;
  };
  function fetch(url, opts) {
    calls.push({ url, opts, body: opts.body && JSON.parse(opts.body) });
    return Promise.resolve({ ok: true, json: async () => ({}) });
  }
  function request(url, opts = {}) {
    calls.push({ url, opts, body: opts.body && JSON.parse(opts.body) });
    const signal = opts.signal;
    if (signal && signal.aborted) return Promise.reject(Object.assign(new Error(), { name: 'AbortError' }));
    return new Promise((resolve, reject) => {
      const abort = () => reject(Object.assign(new Error(), { name: 'AbortError' }));
      if (signal) signal.addEventListener('abort', abort);
      Promise.resolve().then(() => handle(url, opts, calls)).then(value => {
        if (signal) signal.removeEventListener('abort', abort);
        resolve(value);
      }, reject);
    });
  }
  const context = {
    window: { crypto: webcrypto }, Uint8Array, URL, URLSearchParams, AbortController,
    performance: { now: () => clock }, location: { origin: 'http://localhost:9000' },
    dialog, history, fetch, request,
    setTimeout: (fn, ms) => setTimer(fn, ms),
    clearTimeout: id => timers.delete(id),
    setInterval: (fn, ms) => setTimer(fn, ms, true),
    clearInterval: id => timers.delete(id),
    views, mounts, errors,
    showPreparation(title, episode, quality, index, total, retry) {
      const view = { title, episode, quality, index, total, retry, updates: [] };
      views.push(view);
      return (...args) => view.updates.push(args);
    },
    showPreparationError(title, episode, code, retry) { errors.push({ title, episode, code, retry }); },
    showPlayer(url, title, episode, direct, retry, formatError) {
      mounts.push({ url, title, episode, retry, formatError });
    },
    beginModal() { api.invalidate(); },
    apiPath: (url, params) => url + '?' + new URLSearchParams(params),
    streamQuality: stream => stream.quality || ''
  };
  const source = `
    let modalGeneration = 0, activeSession = null, activeAttempt = null, playbackController = null;
    let activeVideo = null, objectUrl = null, playerClose = null;
    const api = {
      start: startPlayback, stage: playbackStage, canTryNext, makeAttemptId,
      close: () => playerClose(),
      invalidate: () => { modalGeneration++; cleanupPlayback(); },
      state: () => ({ activeSession, activeAttempt, playbackController })
    };
    ` + slice('function createAbortController(', 'const $ =') +
    slice('function stopPlayback(', 'function beginModal(') +
    slice('function playbackFailure(', 'function showPreparation(') +
    slice('function startPlayback(', '// Keep the catalog mounted') + '\napi';
  const api = vm.runInNewContext(source, context);
  return {
    api, calls, views, mounts, errors, history, timers,
    async advance(ms) {
      const end = clock + ms;
      while (true) {
        const next = [...timers.entries()].filter(([, t]) => t.at <= end).sort((a, b) => a[1].at - b[1].at)[0];
        if (!next) break;
        const [id, timer] = next;
        clock = timer.at;
        if (timer.repeat) timer.at += timer.delay;
        else timers.delete(id);
        timer.fn();
        await flush();
      }
      clock = end;
      await flush();
    }
  };
}

test('no player is mounted before ready, measured buffering and stop follow the same attempt', async () => {
  const post = deferred(), poll = deferred();
  let polls = 0;
  const h = harness(url => {
    if (url === '/api/play') return post.promise;
    if (url.startsWith('/api/session')) {
      if (++polls === 1) return { state: 'preparing', phase: 'buffering', progress: .42, stalledMs: 0 };
      return poll.promise;
    }
  });
  h.api.start({ id: 't', title: 'Title' }, null, { choices: [{ id: 'one', quality: '360' }] });
  await flush();
  const play = h.calls.find(c => c.url === '/api/play');
  assert.match(play.body.attemptId, /^[0-9a-f]{32}$/);
  assert.equal(h.history.pushes, 1);
  assert.equal(h.mounts.length, 0);
  post.resolve({ sessionId: 's1', url: '/video/s1' });
  await flush();
  assert.equal(h.mounts.length, 0);
  assert.equal(h.views[0].updates.at(-1)[0], 'buffering');
  assert.equal(h.views[0].updates.at(-1)[1], .42);
  await h.advance(800);
  poll.resolve({ state: 'ready', phase: 'ready', progress: 1 });
  await flush();
  assert.equal(h.mounts.length, 1);
  assert.equal(h.mounts[0].url, 'http://localhost:9000/video/s1');
  h.api.close();
  assert.equal(h.history.backs, 1);
  assert.ok(h.calls.some(c => c.url === '/api/stop' && c.body.sessionId === 's1'));
  assert.equal(h.timers.size, 0);
});

test('cancel during a held POST stops by attempt and invalidates late callbacks', async () => {
  const post = deferred();
  const h = harness(url => url === '/api/play' ? post.promise : {});
  h.api.start({ id: 't', title: 'Title' }, null, { choices: [{ id: 'one' }] });
  await flush();
  const attempt = h.calls.find(c => c.url === '/api/play').body.attemptId;
  await h.advance(5000);
  assert.ok(h.views[0].updates.at(-1)[2] >= 5000);
  await h.advance(25000);
  assert.ok(h.views[0].updates.at(-1)[2] >= 30000);
  h.api.close();
  post.resolve({ sessionId: 'late', url: '/video/late' });
  await flush();
  assert.ok(h.calls.some(c => c.url === '/api/stop' && c.body.attemptId === attempt));
  assert.equal(h.mounts.length, 0);
  assert.equal(h.errors.length, 0);
  assert.equal(h.timers.size, 0);
});

test('deadline covers source resolution and a held POST', async () => {
  const pending = deferred();
  const h = harness(() => pending.promise);
  h.api.start({ id: 't', title: 'Title' }, null, { resolveSource: () => pending.promise });
  await h.advance(180000);
  // A resolver must honor its signal, as the real request() does.
  pending.resolve([{ id: 'late' }]);
  await flush();
  assert.equal(h.mounts.length, 0);
  const post = deferred();
  const p = harness(url => url === '/api/play' ? post.promise : {});
  p.api.start({ id: 't', title: 'Title' }, null, { choices: [{ id: 'one' }] });
  await flush();
  await p.advance(180000);
  assert.equal(p.errors[0].code, 'deadline');
  assert.ok(p.calls.some(c => c.url === '/api/stop' && c.body.attemptId));
});

test('only recoverable pre-playback errors advance to another choice', async () => {
  for (const [code, expected] of [['metadata_timeout', 2], ['buffer_timeout', 2],
    ['invalid_media', 2], ['storage', 1], ['internal', 1]]) {
    let count = 0;
    const h = harness(url => {
      if (url === '/api/play') return { sessionId: 's' + (++count), url: '/video/' + count };
      if (url.startsWith('/api/session')) return { state: 'error', errorCode: code };
    });
    h.api.start({ id: 't', title: 'Title' }, null, { choices: [{ id: 'a' }, { id: 'b' }] });
    await flush();
    assert.equal(count, expected, code);
    assert.equal(h.errors[0].code, code);
    assert.equal(h.history.pushes, 1);
  }
});

test('format errors can advance only when choices were supplied, and invalid origins never mount', async () => {
  let count = 0;
  const h = harness(url => {
    if (url === '/api/play') return { sessionId: 's' + (++count), url: '/video/' + count };
    if (url.startsWith('/api/session')) return { state: 'ready', phase: 'ready', progress: 1 };
  });
  h.api.start({ id: 't', title: 'Title' }, null, { choices: [{ id: 'a' }, { id: 'b' }] });
  await flush();
  h.mounts[0].formatError();
  await flush();
  assert.equal(count, 2);
  h.mounts[1].formatError();
  assert.equal(h.errors[0].code, 'invalid_media');
  const bad = harness(url => url === '/api/play' ? { sessionId: 's', url: 'https://other.invalid/video' } : {});
  bad.api.start('Magnet', null, { choices: [{ id: 'a' }] });
  await flush();
  assert.equal(bad.mounts.length, 0);
  assert.ok(bad.calls.some(c => c.url === '/api/stop' && c.body.sessionId === 's'));
});

test('only valid measured initial buffering gets a percentage', () => {
  const h = harness(() => ({}));
  assert.equal(h.api.stage({ phase: 'metadata', progress: .8 }).progress, null);
  assert.equal(h.api.stage({ phase: 'buffering', progress: 0 }).progress, 0);
  for (const value of [-1, 2, NaN, Infinity, '0.5', null]) {
    assert.equal(h.api.stage({ phase: 'buffering', progress: value }).progress, null);
  }
  assert.equal(h.api.stage({ phase: 'buffering', progress: .42 }).progress, .42);
});
