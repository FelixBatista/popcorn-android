const test = require('node:test');
const assert = require('node:assert/strict');
const adaptive = require('../client/adaptive.js');

function fixture() {
  const calls = [], storage = new Map(), changes = [];
  let tick = 0;
  const env = {
    screen: { width: 1280, height: 720 }, devicePixelRatio: 2,
    navigator: { deviceMemory: 4, hardwareConcurrency: 8, connection: { effectiveType: '4g' } },
    document: { createElement: () => ({ canPlayType: type => /avc1|vp09/.test(type) ? 'probably' : '' }) },
    performance: { now: () => tick }, AbortController, setTimeout, clearTimeout,
    localStorage: {
      getItem: key => storage.get(key) || null,
      setItem: (key, value) => storage.set(key, value),
      removeItem: key => storage.delete(key)
    },
    async fetch(url, options) {
      calls.push({ url, options });
      if (url.startsWith('/api/adaptive/status')) {
        return { ok: true, json: async () => ({ bandwidthKbps: 8000, measuredAt: Date.now(),
          origin: 'probe', freeBytes: 123456789, testing: false }) };
      }
      let read = false;
      return { ok: true, headers: { get: () => String(adaptive.PROBE_BYTES) }, body: {
        getReader: () => ({
          async read() {
            if (read) return { done: true };
            read = true;
            tick += 50;
            return { done: false, value: new Uint8Array(adaptive.PROBE_BYTES) };
          },
          async cancel() {}
        })
      } };
    }
  };
  return { env, calls, storage, changes, monitor: adaptive.createMonitor(env, state => changes.push(state)) };
}
async function settle(monitor) {
  for (let i = 0; i < 30 && monitor.snapshot().testing; i++) await new Promise(resolve => setImmediate(resolve));
  await new Promise(resolve => setImmediate(resolve));
}
test('browser capabilities retain unknown values and distinguish supported codecs', () => {
  const f = fixture();
  const cap = adaptive.capabilities(f.env);
  assert.equal(cap.screenHeight, 1440);
  assert.equal(cap.ramMb, 4096);
  assert.equal(cap.cpuCores, 8);
  assert.deepEqual(cap.supportedCodecs, ['avc', 'vp9']);
  assert.deepEqual(adaptive.capabilities({}), {
    screenHeight: null, ramMb: null, cpuCores: null, supportedCodecs: null
  });
});
test('bounded local samples and server bandwidth are combined before one policy margin', async () => {
  const f = fixture();
  f.monitor.start();
  await settle(f.monitor);
  const state = f.monitor.snapshot();
  assert.equal(state.samples.length, 3);
  assert.equal(state.localKbps, adaptive.PROBE_BYTES * 8 / 50);
  assert.equal(state.bandwidthKbps, 8000);
  assert.equal(f.calls.filter(call => call.url.startsWith('/api/probe')).length, 3);
  assert.ok(f.calls.every(call => call.options.cache === 'no-store'));
  const profile = f.monitor.profile('pt-BR', 'en', 1080);
  assert.equal(profile.bandwidthKbps, 8000);
  assert.equal(profile.freeBytes, 123456789);
  assert.equal(profile.overrideHeight, 1080);
  assert.equal(profile.preferredAudio, 'pt-BR');
  f.monitor.start();
  await settle(f.monitor);
  assert.equal(f.calls.filter(call => call.url.startsWith('/api/probe')).length, 3);
  f.monitor.start(true);
  await settle(f.monitor);
  assert.equal(f.calls.filter(call => call.url.startsWith('/api/probe')).length, 6);
  assert.ok(f.calls.some(call => call.url.includes('refresh=1')));
  f.monitor.stop();
});
test('data saver and disabled tests never probe or mistake LAN for WAN', async () => {
  const f = fixture();
  f.env.navigator.connection.saveData = true;
  f.monitor.start(true);
  await settle(f.monitor);
  assert.ok(f.calls.every(call => call.url === '/api/adaptive/status?probe=off'));
  assert.equal(f.monitor.profile('pt', '').bandwidthKbps, null);
  f.env.navigator.connection.saveData = false;
  f.monitor.configure(false);
  await settle(f.monitor);
  assert.ok(f.calls.every(call => call.url === '/api/adaptive/status?probe=off'));
  f.monitor.stop();
});
test('network and display changes discard cached measurements', async () => {
  const f = fixture();
  f.monitor.start();
  await settle(f.monitor);
  assert.equal(f.storage.size, 1);
  f.env.screen.height = 1080;
  f.monitor.screenChanged();
  await settle(f.monitor);
  assert.equal(f.monitor.snapshot().screenHeight, 2160);
  assert.equal(f.calls.filter(call => call.url.startsWith('/api/probe')).length, 6);
  f.monitor.invalidate();
  await settle(f.monitor);
  assert.equal(f.calls.filter(call => call.url.startsWith('/api/probe')).length, 9);
  f.monitor.stop();
});
test('missing WAN data remains unknown even after a successful LAN measurement', async () => {
  const f = fixture();
  const fetch = f.env.fetch;
  f.env.fetch = (url, opts) => url.startsWith('/api/adaptive/status')
    ? Promise.resolve({ ok: true, json: async () => ({ bandwidthKbps: null }) }) : fetch(url, opts);
  f.monitor.start();
  await settle(f.monitor);
  assert.ok(f.monitor.snapshot().localKbps > 0);
  assert.equal(f.monitor.profile('pt', '').bandwidthKbps, null);
  f.monitor.stop();
});
test('an oversized response is rejected and an incomplete sample is not cached', async () => {
  const f = fixture();
  const fetch = f.env.fetch;
  f.env.fetch = (url, opts) => url.startsWith('/api/probe')
    ? Promise.resolve({ ok: true, headers: { get: () => '99999999' } }) : fetch(url, opts);
  f.monitor.start();
  await settle(f.monitor);
  assert.deepEqual(f.monitor.snapshot().samples, []);
  assert.equal(f.storage.size, 0);
  assert.equal(f.monitor.profile('pt', '').bandwidthKbps, null);
  f.monitor.stop();
});
test('decoding queries return conservative profile limits without claiming hardware', async () => {
  const f = fixture();
  const configurations = [];
  f.env.navigator.mediaCapabilities = { async decodingInfo(config) {
    configurations.push(config);
    return { supported: true, smooth: config.video.height <= 1080, powerEfficient: true };
  } };
  const limits = await adaptive.decodeLimits(f.env, { screenHeight: 2160, supportedCodecs: ['avc', 'vp9'] });
  assert.deepEqual(limits, { avc: { maxHeight: 1080 }, vp9: { maxHeight: 1080 } });
  assert.ok(configurations.every(config => config.type === 'file' && config.video.framerate === 30));
  assert.equal(limits.avc.hardwareAccelerated, undefined);
});
