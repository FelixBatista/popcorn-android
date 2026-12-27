const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const app = fs.readFileSync(path.join(__dirname, '../client/app.js'), 'utf8');
const controller = app.slice(app.indexOf('function createAbortController('), app.indexOf('const $ ='));
const request = app.slice(app.indexOf('async function request('), app.indexOf('function apiPath('));

function harness(fetch, nativeAbort = true) {
  const timers = new Map();
  const states = [];
  let nextTimer = 1;
  const context = {
    fetch,
    AbortController: nativeAbort ? AbortController : undefined,
    status(value) { states.push(value); },
    setTimeout(fn, delay) {
      const id = nextTimer++;
      timers.set(id, { fn, delay });
      return id;
    },
    clearTimeout(id) { timers.delete(id); }
  };
  const api = vm.runInNewContext(controller + request + '\n({ request, createAbortController })', context);
  return {
    ...api, timers, states,
    expire() { for (const { fn } of [...timers.values()]) fn(); }
  };
}

test('a stalled catalog request times out and aborts its fetch', async () => {
  let signal;
  const h = harness((_url, options) => {
    signal = options.signal;
    return new Promise(() => {});
  });
  const result = h.request('/api/catalog?type=movie');
  assert.equal(h.timers.size, 1);
  h.expire();
  await assert.rejects(result, /demorou para responder/);
  assert.equal(signal.aborted, true);
  assert.equal(h.timers.size, 0);
  assert.deepEqual(h.states, [false]);
});

test('the deadline also covers a stalled response body', async () => {
  const h = harness(async () => ({ ok: true, json: () => new Promise(() => {}) }));
  const result = h.request('/api/catalog?type=series');
  await Promise.resolve();
  h.expire();
  await assert.rejects(result, /demorou para responder/);
  assert.deepEqual(h.states, [false]);
});

test('navigation cancels requests without reporting a connection failure', async () => {
  const h = harness(() => new Promise(() => {}));
  const route = h.createAbortController();
  const result = h.request('/api/catalog?type=movie', { signal: route.signal });
  route.abort();
  await assert.rejects(result, { name: 'AbortError' });
  assert.equal(h.timers.size, 0);
  assert.deepEqual(h.states, []);
});

test('browsers without AbortController still time out and cancel navigation', async () => {
  let options;
  const h = harness((_url, opts) => {
    options = opts;
    return new Promise(() => {});
  }, false);
  const route = h.createAbortController();
  const first = h.request('/api/catalog', { signal: route.signal });
  assert.equal(options.signal, undefined);
  route.abort();
  await assert.rejects(first, { name: 'AbortError' });
  const second = h.request('/api/catalog');
  h.expire();
  await assert.rejects(second, /demorou para responder/);
  assert.equal(h.timers.size, 0);
});

test('successful catalog requests clear their deadlines', async () => {
  const h = harness(async () => ({ ok: true, json: async () => ({ titles: [] }) }));
  const result = await h.request('/api/catalog');
  assert.equal(result.titles.length, 0);
  assert.equal(h.timers.size, 0);
  assert.deepEqual(h.states, [true]);
});

test('remote posters cannot delay the initial page load', () => {
  const source = app.slice(app.indexOf('function loadPoster('), app.indexOf('function hueFor('));
  const document = { readyState: 'interactive' };
  let onLoad;
  const window = { addEventListener(type, fn) { assert.equal(type, 'load'); onLoad = fn; } };
  const loadPoster = vm.runInNewContext(source + '\nloadPoster', { document, window });
  const image = {};
  loadPoster(image, 'https://example.test/poster.jpg');
  assert.equal(image.src, undefined);
  onLoad();
  assert.equal(image.src, 'https://example.test/poster.jpg');
  document.readyState = 'complete';
  loadPoster(image, 'https://example.test/other.jpg');
  assert.equal(image.src, 'https://example.test/other.jpg');
});
