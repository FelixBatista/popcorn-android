/* Browser capability and bounded network measurements for adaptive playback. */
(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.PopcornAdaptive = api;
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  'use strict';

  const MAX_AGE = 15 * 60 * 1000;
  const PROBE_BYTES = 256 * 1024;
  const PROBE_DEADLINE = 1500;
  const CACHE_KEY = 'popcorn-web-v1:adaptive-measurement';
  const CODECS = {
    avc: 'video/mp4; codecs="avc1.42E01E"',
    hevc: 'video/mp4; codecs="hvc1.1.6.L93.B0"',
    vp9: 'video/webm; codecs="vp09.00.10.08"',
    av1: 'video/mp4; codecs="av01.0.05M.08"'
  };
  const DECODE_CODECS = {
    avc: 'video/mp4; codecs="avc1.640033"',
    hevc: 'video/mp4; codecs="hvc1.1.6.L153.B0"',
    vp9: 'video/webm; codecs="vp09.00.51.08"',
    av1: 'video/mp4; codecs="av01.0.13M.08"'
  };
  const DECODE_LEVELS = [[360, 1000], [480, 2000], [720, 4000], [1080, 8000], [1440, 16000], [2160, 32000], [4320, 80000]];
  function median(values) {
    const sorted = values.filter(n => Number.isFinite(n) && n > 0).sort((a, b) => a - b);
    if (!sorted.length) return null;
    const middle = Math.floor(sorted.length / 2);
    return sorted.length % 2 ? sorted[middle] : (sorted[middle - 1] + sorted[middle]) / 2;
  }
  function capabilities(env) {
    const nav = env.navigator || {};
    const screen = env.screen || {};
    const ratio = Number(env.devicePixelRatio) || 1;
    const width = Number(screen.width) || Number(env.innerWidth) || 0;
    const height = Number(screen.height) || Number(env.innerHeight) || 0;
    const screenHeight = width > 0 && height > 0 ? Math.min(8640, Math.round(Math.min(width, height) * ratio)) : null;
    const memory = Number(nav.deviceMemory);
    const ramMb = Number.isFinite(memory) && memory > 0 ? Math.round(memory * 1024) : null;
    const cores = Number(nav.hardwareConcurrency);
    const cpuCores = Number.isSafeInteger(cores) && cores > 0 ? cores : null;
    let supportedCodecs = null;
    try {
      const video = env.document.createElement('video');
      if (typeof video.canPlayType === 'function') {
        supportedCodecs = Object.keys(CODECS).filter(codec => !!video.canPlayType(CODECS[codec]));
      }
    } catch { /* The browser may not expose media capabilities. */ }
    return { screenHeight, ramMb, cpuCores, supportedCodecs };
  }
  function connection(env) {
    return (env.navigator || {}).connection || (env.navigator || {}).mozConnection || (env.navigator || {}).webkitConnection;
  }
  function restricted(env) {
    const net = connection(env);
    return !!(net && (net.saveData || net.metered || /^(slow-2g|2g)$/.test(net.effectiveType || '')));
  }
  function signature(env) {
    const net = connection(env);
    const cap = capabilities(env);
    // Browsers do not reveal SSIDs. A connection change event invalidates this key.
    return [net && net.type || '', net && net.effectiveType || '', !!(net && net.saveData),
      cap.screenHeight || '', Number(env.devicePixelRatio) || 1].join('|');
  }
  function clock(env) {
    return env.performance && typeof env.performance.now === 'function' ? env.performance.now() : Date.now();
  }
  async function decodeLimits(env, cap) {
    const media = (env.navigator || {}).mediaCapabilities;
    if (!media || typeof media.decodingInfo !== 'function' || !cap.supportedCodecs) return {};
    const levels = DECODE_LEVELS.filter(([height]) => !cap.screenHeight || height <= cap.screenHeight);
    if (!levels.length) return {};
    const results = {};
    let timer;
    let expired = false;
    const deadline = new Promise(resolve => {
      timer = env.setTimeout(() => { expired = true; resolve(); }, 1200);
    });
    const work = Promise.all(cap.supportedCodecs.map(async codec => {
      const reports = await Promise.all(levels.map(async ([height, bitrate]) => {
        try {
          const info = await media.decodingInfo({ type: 'file', video: {
            contentType: DECODE_CODECS[codec], width: Math.round(height * 16 / 9), height,
            bitrate: bitrate * 1000, framerate: 30
          } });
          return typeof info.supported === 'boolean' && typeof info.smooth === 'boolean'
            ? { height, smooth: info.supported && info.smooth } : null;
        } catch { return null; }
      }));
      if (expired || reports.some(report => !report)) return;
      const smooth = reports.filter(report => report.smooth);
      if (!smooth.length) return;
      const highest = smooth[smooth.length - 1].height;
      // Only report a bound when a higher sampled profile is confirmed unsmooth.
      // powerEfficient is a browser hint and does not establish hardware decoding.
      if (reports.some(report => report.height > highest && !report.smooth)) results[codec] = { maxHeight: highest };
    }));
    try { await Promise.race([work, deadline]); }
    finally { env.clearTimeout(timer); }
    return results;
  }
  function controller(env) {
    if (typeof env.AbortController === 'function') return new env.AbortController();
    const signal = { aborted: false };
    return { signal, abort() { signal.aborted = true; } };
  }
  async function sample(env, signal) {
    const options = { cache: 'no-store', credentials: 'same-origin' };
    if (typeof env.AbortController === 'function') options.signal = signal;
    const requestStart = clock(env);
    const response = await env.fetch('/api/probe?bytes=' + PROBE_BYTES, options);
    if (!response.ok || signal.aborted) throw new Error('Teste indisponível.');
    const length = response.headers && response.headers.get('Content-Length');
    if (length && Number(length) !== PROBE_BYTES) throw new Error('Amostra inválida.');
    // Fetch resolves after headers. Time the useful body independently of connection setup.
    const start = clock(env);
    let bytes = 0;
    if (response.body && typeof response.body.getReader === 'function') {
      const reader = response.body.getReader();
      while (!signal.aborted) {
        const part = await reader.read();
        if (part.done) break;
        bytes += part.value.byteLength;
        if (bytes > PROBE_BYTES) { await reader.cancel(); throw new Error('Amostra inválida.'); }
      }
    } else {
      bytes = (await response.arrayBuffer()).byteLength;
    }
    const end = clock(env);
    // A very fast response can be buffered before fetch resolves. Its complete
    // request duration gives a conservative estimate when body timing is zero.
    const elapsed = end - start || end - requestStart;
    if (signal.aborted || bytes !== PROBE_BYTES || elapsed <= 0) throw new Error('Amostra insuficiente.');
    return Math.min(10000000, bytes * 8 / elapsed);
  }
  function createMonitor(env, onChange) {
    let local = null;
    let server = null;
    let testing = false;
    let enabled = true;
    let generation = 0;
    let active = null;
    let timeout = null;
    let poll = null;
    let activeSignature = signature(env);
    let lastCapability = capabilities(env);
    let decoding = {};
    let decodingKey = '';
    const now = () => Date.now();
    const notify = () => { if (onChange) onChange(snapshot()); };
    function restore() {
      try {
        const saved = JSON.parse(env.localStorage.getItem(CACHE_KEY));
        if (saved && saved.signature === activeSignature && Number.isFinite(saved.measuredAt) &&
            now() >= saved.measuredAt && now() - saved.measuredAt < MAX_AGE &&
            Array.isArray(saved.samples) && saved.samples.length <= 3 &&
            median(saved.samples) !== null) local = saved;
      } catch { /* Storage is optional. */ }
    }
    function save() {
      try { env.localStorage.setItem(CACHE_KEY, JSON.stringify(local)); } catch { /* Storage is optional. */ }
    }
    function snapshot() {
      const localSpeed = local && local.samples.length >= 2 ? median(local.samples) : null;
      const serverSpeed = server && Number.isFinite(server.bandwidthKbps) && server.bandwidthKbps > 0
        ? server.bandwidthKbps : null;
      const bandwidthKbps = localSpeed && serverSpeed
        ? Math.max(1, Math.round(Math.min(localSpeed, serverSpeed))) : null;
      return { ...lastCapability, decodeLimits: { ...decoding }, samples: local ? local.samples.slice() : [],
        localKbps: localSpeed || null, serverKbps: serverSpeed, bandwidthKbps,
        measuredAt: local && local.measuredAt || null,
        serverMeasuredAt: server && server.measuredAt || null,
        serverOrigin: server && server.origin || 'unknown',
        freeBytes: server && Number.isFinite(server.freeBytes) ? server.freeBytes : null,
        testing: testing || !!(server && server.testing), restricted: restricted(env), enabled };
    }
    function stop() {
      generation++;
      if (active) active.abort();
      active = null;
      if (timeout !== null) env.clearTimeout(timeout);
      if (poll !== null) env.clearTimeout(poll);
      timeout = poll = null;
      testing = false;
    }
    async function localProbe(token) {
      const control = controller(env);
      active = control;
      const samples = [];
      let expired = false;
      const deadline = new Promise(resolve => {
        timeout = env.setTimeout(() => { expired = true; control.abort(); resolve(); }, PROBE_DEADLINE);
      });
      const work = (async () => {
        for (let i = 0; i < 3 && !control.signal.aborted; i++) {
          try {
            const result = await sample(env, control.signal);
            if (!control.signal.aborted && token === generation) {
              samples.push(result);
              local = { signature: activeSignature, measuredAt: now(), samples: samples.slice() };
              notify();
            }
          } catch { /* Continue within the same three-request budget. */ }
        }
      })();
      try { await Promise.race([work, deadline]); }
      finally {
        if (token === generation) {
          control.abort();
          active = null;
          if (timeout !== null) env.clearTimeout(timeout);
          timeout = null;
          testing = false;
          // Keep the last complete valid measurement when a new test fails.
          if (samples.length >= 2 && !expired) save();
          else if (samples.length < 2) { local = null; restore(); }
          notify();
        }
      }
    }
    async function status(token, force, attempts = 0) {
      try {
        const canProbe = enabled && !restricted(env);
        const query = canProbe ? '?probe=on' + (force ? '&refresh=1' : '') : '?probe=off';
        const response = await env.fetch('/api/adaptive/status' + query, {
          cache: 'no-store', credentials: 'same-origin'
        });
        if (!response.ok) return;
        const data = await response.json();
        if (token !== generation) return;
        server = data && typeof data === 'object' ? data : null;
        notify();
        if (server && server.testing && attempts < 20) {
          poll = env.setTimeout(() => { poll = null; status(token, false, attempts + 1); }, 2000);
        }
      } catch { /* A missing server estimate stays unknown. */ }
    }
    function start(force = false) {
      stop();
      const token = generation;
      const nextSignature = signature(env);
      if (nextSignature !== activeSignature) {
        activeSignature = nextSignature;
        local = null;
        server = null;
      }
      lastCapability = capabilities(env);
      const capKey = JSON.stringify(lastCapability);
      if (capKey !== decodingKey) {
        decodingKey = capKey;
        decoding = {};
        decodeLimits(env, lastCapability).then(limits => {
          if (decodingKey !== capKey) return;
          decoding = limits;
          notify();
        }).catch(() => {});
      }
      if (!local) restore();
      const fresh = local && now() >= local.measuredAt && now() - local.measuredAt < MAX_AGE;
      if (!enabled || restricted(env)) local = null;
      testing = !!(enabled && !restricted(env) && (force || !fresh) && typeof env.fetch === 'function');
      notify();
      if (typeof env.fetch !== 'function') { testing = false; notify(); return; }
      status(token, force);
      if (testing) localProbe(token);
    }
    function configure(value) { enabled = !!value; start(false); }
    function invalidate() {
      stop();
      local = null;
      server = null;
      try { env.localStorage.removeItem(CACHE_KEY); } catch { /* Storage is optional. */ }
      activeSignature = signature(env);
      start(true);
    }
    restore();
    return { start, stop, configure, invalidate, snapshot,
      screenChanged() { if (signature(env) !== activeSignature) invalidate(); },
      profile(preferredAudio, originalLanguage, overrideHeight = null) {
        const state = snapshot();
        return { screenHeight: state.screenHeight, bandwidthKbps: state.bandwidthKbps,
          ramMb: state.ramMb, freeBytes: state.freeBytes, supportedCodecs: state.supportedCodecs,
          decodeLimits: state.decodeLimits,
          preferredAudio: preferredAudio || '', originalLanguage: originalLanguage || '',
          overrideHeight: overrideHeight || null };
      } };
  }
  return { createMonitor, capabilities, restricted, median, sample, decodeLimits, signature, PROBE_BYTES, MAX_AGE };
});
