(function () {
'use strict';

// Keep the catalog usable on Safari versions without these DOM APIs.
if (typeof Element !== 'undefined' && !Element.prototype.replaceChildren) {
  Element.prototype.replaceChildren = function () {
    while (this.firstChild) this.removeChild(this.firstChild);
    for (let i = 0; i < arguments.length; i++) {
      const child = arguments[i];
      this.appendChild(typeof child === 'string' ? document.createTextNode(child) : child);
    }
  };
}
function createAbortController() {
  if (typeof AbortController === 'function') return new AbortController();
  const listeners = [];
  const signal = {
    aborted: false,
    addEventListener(type, listener) { if (type === 'abort') listeners.push(listener); },
    removeEventListener(type, listener) {
      if (type !== 'abort') return;
      const index = listeners.indexOf(listener);
      if (index >= 0) listeners.splice(index, 1);
    }
  };
  return {
    signal,
    abort() {
      if (signal.aborted) return;
      signal.aborted = true;
      listeners.slice().forEach(listener => listener());
    }
  };
}
const $ = (selector) => document.querySelector(selector);
const content = $('#view-content');
const feature = $('#feature');
const dialog = $('#detail-dialog');
// Older Safari versions need a basic full-screen dialog fallback.
if (dialog && typeof dialog.showModal !== 'function') {
  let previousFocus = null;
  let previousOverflow = '';
  dialog.style.display = 'none';
  dialog.style.zIndex = '1000';
  dialog.setAttribute('role', 'dialog');
  dialog.setAttribute('aria-modal', 'true');
  dialog.showModal = function () {
    previousFocus = document.activeElement;
    previousOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    dialog.open = true;
    dialog.setAttribute('open', '');
    dialog.style.display = 'block';
  };
  dialog.close = function () {
    if (!dialog.open) return;
    dialog.open = false;
    dialog.removeAttribute('open');
    dialog.style.display = 'none';
    document.body.style.overflow = previousOverflow;
    const event = document.createEvent('Event');
    event.initEvent('close', false, false);
    dialog.dispatchEvent(event);
    if (previousFocus && previousFocus.focus) previousFocus.focus();
  };
  document.addEventListener('keydown', function (event) {
    if (!dialog.open || (event.key !== 'Escape' && event.key !== 'Esc')) return;
    const cancel = document.createEvent('Event');
    cancel.initEvent('cancel', false, true);
    if (dialog.dispatchEvent(cancel)) dialog.close();
    event.preventDefault();
  });
}
const dialogContent = $('#dialog-content');
const searchInput = $('#search-input');
const views = { explorar: 'Explorar', filmes: 'Filmes', series: 'Séries', lista: 'Minha lista', abrir: 'Abrir mídia', buscar: 'Busca', configuracoes: 'Configurações' };
const typeName = { movie: 'Filme', series: 'Série' };
const searchTypes = [
  { value: 'all', label: 'Todos' },
  { value: 'movie', label: 'Filmes' },
  { value: 'series', label: 'Séries' }
];
const storagePrefix = 'popcorn-web-v1:';
let favorites = readStore('favorites', {});
let progress = readStore('progress', {});
let preferences = readStore('preferences', {});
let detailsController = null;
let currentView = 'explorar';
let currentFeature = null;
let routeController = null;
let searchTimer = null;
let searchComposing = false;
let selectedSearchType = 'all';
let searchResults = null;
let modalGeneration = 0;
let optionsController = null;
let activeSession = null;
let activeAttempt = null;
let playbackController = null;
let objectUrl = null;
let activeVideo = null;
let playerClose = null;
let toastTimer = null;
let previousSearchView = 'explorar';
let connectionState = null;
let adaptiveMonitor = null;
let adaptiveHomeDecision = null;
let adaptiveHomeFailed = false;
let adaptiveHomeKey = '';
let adaptiveHomeGeneration = 0;
let adaptiveDetailRefresh = null;
let adaptiveDialogReturn = null;
let adaptiveExplanationUpdate = null;
const adaptiveHeights = [360, 480, 720, 1080, 1440, 2160, 4320];

function heightLabel(height) {
  return ({ 1440: '2K', 2160: '4K', 4320: '8K' })[height] || (height ? height + 'p' : 'desconhecida');
}
function validHeight(value) {
  const n = Number(value);
  return adaptiveHeights.includes(n) ? n : null;
}
function defaultHeight() { return validHeight(preferences.defaultHeight); }
function automaticProfileLabel() {
  const ceiling = adaptiveHomeDecision && validHeight(adaptiveHomeDecision.ceiling);
  if (ceiling) return 'Automático · ' + heightLabel(ceiling);
  if (adaptiveHomeDecision) return 'Automático · estimativa indisponível';
  return adaptiveHomeFailed ? 'Automático · estimativa indisponível' : 'Automático · avaliando';
}
function paintProfileLabels() {
  const setting = $('#settings-default-height');
  if (setting) setting.textContent = defaultHeight()
    ? 'Padrão fixo · ' + heightLabel(defaultHeight()) : automaticProfileLabel();
  const options = document.querySelectorAll('#adaptive-dialog [data-profile-height]');
  options.forEach(option => {
    const height = validHeight(option.dataset.profileHeight);
    if (!height) {
      const label = option.querySelector('span');
      if (label) label.textContent = automaticProfileLabel();
    }
  });
}
function adaptiveProfile(originalLanguage = '', overrideHeight = null) {
  return adaptiveMonitor ? adaptiveMonitor.profile(preferredAudioValue(), originalLanguage, overrideHeight) : {
    screenHeight: null, bandwidthKbps: null, ramMb: null, freeBytes: null, supportedCodecs: null,
    preferredAudio: preferredAudioValue(), originalLanguage, overrideHeight
  };
}
async function adaptiveDecision(streams, originalLanguage, overrideHeight, signal) {
  const control = createAbortController();
  const cancel = () => control.abort();
  if (signal && signal.aborted) cancel();
  else if (signal) signal.addEventListener('abort', cancel);
  const timer = setTimeout(cancel, 5000);
  try {
    const data = await request('/api/adaptive', {
      method: 'POST', signal: control.signal,
      body: JSON.stringify({ profile: adaptiveProfile(originalLanguage, overrideHeight),
        sourceIds: streams.map(stream => stream.id).slice(0, 1024) })
    });
    if (!data || !Array.isArray(data.orderedIds) || !Array.isArray(data.compatibleIds)) {
      throw new Error('Decisão indisponível.');
    }
    return data;
  } finally {
    clearTimeout(timer);
    if (signal) signal.removeEventListener('abort', cancel);
  }
}
function decisionStreams(streams, decision) {
  if (!decision || !decision.sourceId) return [];
  const byId = new Map(streams.map(stream => [stream.id, stream]));
  const ids = [decision.sourceId, ...decision.orderedIds];
  return [...new Set(ids)].map(id => byId.get(id)).filter(Boolean);
}
// An unknown count ranks below a known zero. Only verified provider counts
// meeting the minimum are eligible for automatic playback.
function seedCount(stream) {
  return Number.isSafeInteger(stream && stream.seeds) && stream.seeds >= 0 ? stream.seeds : -1;
}
function enoughSeeders(stream) { return seedCount(stream) >= 20; }
function seedAvailability(stream) {
  const count = seedCount(stream);
  return count < 0 ? 'Seeders desconhecidos' : count + (count === 1 ? ' seeder' : ' seeders');
}
function rankVersionSources(streams, originalLanguage) {
  const targets = [...new Set([preferredAudioValue(), 'en', normalizeLanguage(originalLanguage)].filter(Boolean))];
  function audioRank(stream) {
    const declared = stream.audioEvidence === 'unknown' ? [] : streamLanguages(stream.audioLanguages);
    const hints = declared.length ? [] : streamLanguages(stream.languageHints);
    for (let i = 0; i < targets.length; i++) {
      const match = languageMatch(declared, targets[i]);
      if (match < 2) return [0, i, match];
    }
    if (!declared.length) {
      for (let i = 0; i < targets.length; i++) {
        const match = languageMatch(hints, targets[i]);
        if (match < 2) return [1, i, match];
      }
      return [2, 0, 0];
    }
    return [3, 0, 0];
  }
  // The full manual list includes sources outside the automatic ceiling.
  return streams.slice().sort((a, b) => {
    const seeds = seedCount(b) - seedCount(a);
    if (seeds) return seeds;
    const left = audioRank(a), right = audioRank(b);
    for (let i = 0; i < left.length; i++) if (left[i] !== right[i]) return left[i] - right[i];
    const height = Number(streamQuality(b) || 0) - Number(streamQuality(a) || 0);
    if (height) return height;
    const codec = Number(!!streamFormat(b).video) - Number(!!streamFormat(a).video);
    if (codec) return codec;
    return String(a.id || '') < String(b.id || '') ? -1 : String(a.id || '') > String(b.id || '') ? 1 : 0;
  });
}
function audioAvailability(stream) {
  if (!stream) return 'Áudio desconhecido · seeders desconhecidos';
  const announced = stream.audioEvidence === 'unknown' ? [] : streamLanguages(stream.audioLanguages);
  const hints = announced.length ? [] : streamLanguages(stream.languageHints);
  const preferred = preferredAudioValue();
  const language = announced.find(tag => languageMatch([tag], preferred) === 0) ||
    announced.find(tag => languageMatch([tag], preferred) === 1) || announced[0];
  const audio = language ? languageLabel(language) : hints.length ? 'Idioma sugerido · ' + languageLabel(hints[0]) : 'Áudio desconhecido';
  const seeds = seedAvailability(stream);
  return audio + ' · ' + seeds;
}
function decisionExplanation(decision, streams) {
  if (!decision) return 'As fontes ainda estão sendo avaliadas.';
  const ceiling = validHeight(decision.ceiling);
  const chosen = streams.find(stream => stream.id === decision.sourceId);
  const parts = [ceiling ? 'O limite estimado para este aparelho é ' + heightLabel(ceiling) + '.' : 'O limite do aparelho ainda é incerto.'];
  if (chosen) {
    const height = streamQuality(chosen);
    parts.push('A recomendação é ' + (height ? heightLabel(height) : 'uma versão disponível') + ' · ' + audioAvailability(chosen) + '.');
    parts.push('A seleção busca a maior resolução viável, procura o áudio preferido e escolhe a versão com mais seeders nessa combinação.');
    parts.push('Se faltar o áudio preferido, tenta outro idioma na mesma resolução antes de reduzir a qualidade.');
  } else parts.push('Nenhuma fonte compatível com pelo menos 20 seeders foi identificada.');
  if (decision.reason) parts.push(String(decision.reason));
  return parts.join(' ');
}
function openAdaptiveDialog(title, build, opener) {
  const modal = $('#adaptive-dialog');
  const body = $('#adaptive-dialog-content');
  if (modal.open) return;
  adaptiveDialogReturn = opener || document.activeElement;
  body.replaceChildren();
  const close = button('Fechar', null, 'dialog-close', 'close-adaptive', () => closeAdaptiveDialog());
  close.replaceChildren(icon('close'));
  close.setAttribute('aria-label', 'Fechar');
  const h = el('h2', 'dialog-heading', title);
  h.id = 'adaptive-dialog-title';
  h.tabIndex = -1;
  body.append(close, h);
  build(body);
  if (typeof modal.showModal === 'function') modal.showModal();
  else {
    modal.setAttribute('open', '');
    modal.setAttribute('role', 'dialog');
    modal.setAttribute('aria-modal', 'true');
    modal.classList.add('adaptive-fallback');
  }
  h.focus();
}
function closeAdaptiveDialog() {
  const modal = $('#adaptive-dialog');
  if (typeof modal.close === 'function') modal.close();
  else {
    modal.removeAttribute('open');
    finishAdaptiveDialog();
  }
}
function finishAdaptiveDialog() {
  const focus = adaptiveDialogReturn;
  adaptiveDialogReturn = null;
  adaptiveExplanationUpdate = null;
  if (focus && focus.isConnected && focus.focus) focus.focus();
}
function openExplanation(getState, opener) {
  openAdaptiveDialog('Como a resolução é escolhida', body => {
    const copy = el('p', 'adaptive-dialog-copy');
    copy.setAttribute('role', 'status');
    adaptiveExplanationUpdate = () => {
      const [decision, streams, failed] = getState();
      copy.textContent = failed ? 'Não foi possível avaliar as fontes. Tente novamente ao assistir.' :
        decisionExplanation(decision, streams);
    };
    adaptiveExplanationUpdate();
    body.append(copy);
    body.append(button('Fechar', null, 'btn btn-secondary', 'close-explanation', closeAdaptiveDialog));
  }, opener);
}
function openResolutionWarning(height, ceiling, opener) {
  openAdaptiveDialog('Resolução acima da estimativa', body => {
    const estimate = ceiling > 0 ? ' A estimativa para este aparelho e conexão é de até ' + heightLabel(ceiling) + '.' :
      ' A capacidade medida para este aparelho e conexão está abaixo da menor resolução de referência.';
    body.append(el('p', 'adaptive-dialog-copy', 'Você escolheu ' + heightLabel(height) + '.' + estimate +
      ' A reprodução pode apresentar pausas.'));
    body.append(button('Fechar', null, 'btn btn-secondary', 'close-explanation', closeAdaptiveDialog));
  }, opener);
}
function saveDefaultHeight(height) {
  preferences = { ...preferences, defaultHeight: height || null };
  writeStore('preferences', preferences);
  if (adaptiveMonitor) paintAdaptive(adaptiveMonitor.snapshot());
  paintProfileLabels();
}
function openProfileSelector(opener) {
  const ceiling = adaptiveHomeDecision && validHeight(adaptiveHomeDecision.ceiling);
  openAdaptiveDialog('Resolução padrão neste aparelho', body => {
    body.append(el('p', 'adaptive-dialog-copy', ceiling ?
      'O limite automático estimado é ' + heightLabel(ceiling) + '.' : 'O limite automático está sendo estimado.'));
    const list = el('div', 'adaptive-choices');
    const options = [null, ...adaptiveHeights];
    for (const height of options) {
      const label = height ? heightLabel(height) : automaticProfileLabel();
      const option = button(label, null, 'option adaptive-choice', 'profile-height', () => {
        saveDefaultHeight(height);
        closeAdaptiveDialog();
        notify(height ? 'Resolução padrão alterada.' : 'Resolução automática ativada.');
      });
      option.dataset.profileHeight = String(height || 0);
      option.setAttribute('aria-pressed', String(defaultHeight() === height));
      list.append(option);
    }
    body.append(list);
  }, opener);
}
function paintAdaptive(state) {
  const local = $('#adaptive-local');
  local.textContent = state.localKbps ? (state.localKbps / 1000).toFixed(1).replace('.', ',') + ' Mb/s' :
    state.restricted ? 'Teste evitado' : state.testing ? 'Medindo…' : 'Indisponível';
  const chart = $('#adaptive-chart');
  const samples = state.samples || [];
  const max = Math.max(...samples, 1);
  const points = samples.map((value, i) => (samples.length < 2 ? 60 : 4 + i * 112 / (samples.length - 1)) + ',' + (27 - value / max * 23)).join(' ');
  chart.querySelector('polyline').setAttribute('points', points);
  chart.setAttribute('aria-label', samples.length ? 'Amostras locais em megabits por segundo: ' +
    samples.map(n => (n / 1000).toFixed(1)).join(', ') : 'Ainda sem amostras de velocidade');
  const device = [state.screenHeight ? 'Tela ' + state.screenHeight + ' px' : 'Tela desconhecida',
    state.ramMb ? (state.ramMb / 1024).toLocaleString('pt-BR') + ' GB RAM' : 'RAM desconhecida',
    state.cpuCores ? state.cpuCores + ' núcleos lógicos' : 'CPU desconhecida'].join(' · ');
  $('#adaptive-device').textContent = device;
  const network = state.serverKbps ? 'Internet do servidor ~' + (state.serverKbps / 1000).toFixed(1).replace('.', ',') + ' Mb/s' : 'Internet do servidor desconhecida';
  $('#adaptive-network').textContent = network + (state.testing ? ' · atualizando' : '');
  $('#adaptive-decoding').textContent = Object.keys(state.decodeLimits || {}).length
    ? 'Decodificação estimada · GPU e aceleração desconhecidas' : 'GPU e aceleração desconhecidas';
  const fixed = $('#adaptive-default');
  fixed.hidden = !defaultHeight();
  fixed.textContent = defaultHeight() ? 'Padrão fixo · ' + heightLabel(defaultHeight()) : '';
  const settingStatus = $('#adaptive-settings-status');
  if (settingStatus) settingStatus.textContent = network + (state.restricted ? ' · economia de dados detectada' : '');
  const retry = $('#adaptive-retest');
  if (retry) retry.disabled = !state.enabled || state.restricted || state.testing;
  const key = JSON.stringify(adaptiveProfile());
  if (key !== adaptiveHomeKey) {
    adaptiveHomeKey = key;
    const generation = ++adaptiveHomeGeneration;
    adaptiveDecision([], '', null).then(decision => {
      if (generation !== adaptiveHomeGeneration) return;
      adaptiveHomeDecision = decision;
      adaptiveHomeFailed = false;
      paintProfileLabels();
      const ceiling = validHeight(decision.ceiling);
      $('#adaptive-ceiling').textContent = ceiling ? 'Até ' + heightLabel(ceiling) : 'Estimativa indisponível';
    }).catch(() => {
      if (generation !== adaptiveHomeGeneration) return;
      adaptiveHomeDecision = null;
      adaptiveHomeFailed = true;
      paintProfileLabels();
      $('#adaptive-ceiling').textContent = 'Até 720p · provisório';
      // Permit a later measurement or explicit retry to refresh the decision.
      adaptiveHomeKey = '';
    });
  }
  if (adaptiveDetailRefresh) adaptiveDetailRefresh();
}
function renderPlaybackSettings() {
  showHeading('Configurações', 'Preferências de reprodução neste aparelho.');
  const section = el('section', 'playback-settings');
  section.append(el('h2', '', 'Reprodução'));
  const profile = button('Alterar resolução padrão', 'settings', 'btn btn-secondary', 'change-profile', () => openProfileSelector(profile));
  const defaultLabel = el('p', 'help-text', defaultHeight() ? 'Padrão fixo · ' + heightLabel(defaultHeight()) : automaticProfileLabel());
  defaultLabel.id = 'settings-default-height';
  section.append(defaultLabel, profile);
  const audioLabel = el('label', 'settings-audio');
  audioLabel.append(el('span', '', 'Áudio preferido'));
  const audio = el('select');
  const savedAudio = normalizeLanguage(preferences.preferredAudio);
  audio.add(new Option('Seguir navegador', ''));
  for (const tag of new Set(['pt-BR', 'pt-PT', 'en', ...(savedAudio ? [savedAudio] : [])])) {
    audio.add(new Option(languageLabel(tag), tag));
  }
  audio.value = savedAudio;
  audio.addEventListener('change', () => {
    preferences = { ...preferences, preferredAudio: normalizeLanguage(audio.value) };
    writeStore('preferences', preferences);
    if (adaptiveMonitor) paintAdaptive(adaptiveMonitor.snapshot());
  });
  audioLabel.append(audio);
  section.append(audioLabel);
  const label = el('label', 'measurement-toggle');
  const toggle = el('input');
  toggle.type = 'checkbox';
  toggle.checked = preferences.measurementEnabled !== false;
  label.append(toggle, el('span', '', 'Permitir testes de conexão'));
  toggle.addEventListener('change', () => {
    preferences = { ...preferences, measurementEnabled: toggle.checked };
    writeStore('preferences', preferences);
    if (adaptiveMonitor) adaptiveMonitor.configure(toggle.checked);
  });
  section.append(label, el('p', 'help-text', 'O navegador mede a conexão local. O servidor pode consultar o serviço de teste de velocidade configurado, incluindo a Cloudflare. A medição pode consumir dados e a velocidade real dos torrents varia.'));
  const statusText = el('p', 'help-text');
  statusText.id = 'adaptive-settings-status';
  const retest = button('Testar novamente', 'refresh', 'btn btn-secondary', 'retest', () => {
    if (adaptiveMonitor) adaptiveMonitor.start(true);
  });
  retest.id = 'adaptive-retest';
  section.append(statusText, retest);
  content.append(section);
  if (adaptiveMonitor) paintAdaptive(adaptiveMonitor.snapshot());
}

function readStore(key, fallback) {
  try {
    const value = JSON.parse(localStorage.getItem(storagePrefix + key));
    return value && typeof value === 'object' && !Array.isArray(value) ? value : fallback;
  } catch { return fallback; }
}
function writeStore(key, value) {
  try { localStorage.setItem(storagePrefix + key, JSON.stringify(value)); } catch { /* Storage may be disabled. */ }
}
function el(tag, className = '', text = '') {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== '') node.textContent = text;
  return node;
}
function icon(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('class', 'icon');
  svg.setAttribute('aria-hidden', 'true');
  const use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
  use.setAttribute('href', '#i-' + name);
  svg.append(use);
  return svg;
}
function button(label, iconName, className, action, fn) {
  const b = el('button', className || 'btn btn-secondary');
  b.type = 'button';
  if (action) b.dataset.action = action;
  if (iconName) b.append(icon(iconName));
  b.append(el('span', '', label));
  b.addEventListener('click', fn);
  return b;
}
function notify(message) {
  const toast = $('#toast');
  toast.textContent = message;
  toast.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { toast.hidden = true; }, 3000);
}
function status(connected) {
  if (connectionState === connected) return;
  connectionState = connected;
  $('#status-dot').className = 'status-dot ' + (connected ? 'connected' : 'disconnected');
  $('#connection-text').textContent = connected ? 'Conectado' : 'Sem conexão';
  $('.local-status').setAttribute('aria-label', 'Servidor local: ' + (connected ? 'conectado' : 'sem conexão'));
}
function announce(message) { $('#route-status').textContent = message; }
async function request(path, options = {}) {
  // Session polling has its own playback deadline. Other GETs must leave the
  // loading state even if the response headers or body never arrive.
  const { playback, ...settings } = options;
  const timed = !playback && (settings.method || 'GET').toUpperCase() === 'GET' && path.split('?')[0] !== '/api/session';
  const controller = timed ? createAbortController() : null;
  const externalSignal = options.signal;
  const fetchOptions = { ...settings, headers: { Accept: 'application/json', ...(options.body ? { 'Content-Type': 'application/json' } : {}), ...options.headers } };
  if (controller) fetchOptions.signal = controller.signal;
  // Older browsers cannot accept a shim signal in fetch.
  if (typeof AbortController !== 'function') delete fetchOptions.signal;
  let timer = null;
  let onAbort = null;
  let timedOut = false;
  const cancellation = (timed || externalSignal) ? new Promise((resolve, reject) => {
    onAbort = () => {
      if (controller) controller.abort();
      const error = new Error('Solicitação cancelada.');
      error.name = 'AbortError';
      reject(error);
    };
    if (externalSignal) {
      if (externalSignal.aborted) onAbort();
      else if (externalSignal.addEventListener) externalSignal.addEventListener('abort', onAbort);
    }
    if (timed) timer = setTimeout(() => {
      timedOut = true;
      if (controller) controller.abort();
      reject(new Error('O servidor demorou para responder. Verifique a conexão e tente novamente.'));
    }, 35000);
  }) : null;
  const readResponse = async () => {
    if (externalSignal && externalSignal.aborted) {
      const error = new Error('Solicitação cancelada.');
      error.name = 'AbortError';
      throw error;
    }
    const response = await fetch(path, fetchOptions);
    let body;
    try { body = await response.json(); }
    catch (error) {
      if (error.name === 'AbortError') throw error;
      throw new Error('O servidor retornou uma resposta inválida.');
    }
    if (timedOut || (externalSignal && externalSignal.aborted)) {
      const error = new Error('Solicitação cancelada.');
      error.name = 'AbortError';
      throw error;
    }
    status(true);
    if (!response.ok) throw new Error(body.error || 'Falha na solicitação (' + response.status + ').');
    return body;
  };
  try {
    return await (cancellation ? Promise.race([readResponse(), cancellation]) : readResponse());
  } catch (error) {
    if (timedOut) {
      status(false);
      throw new Error('O servidor demorou para responder. Verifique a conexão e tente novamente.');
    }
    if (error.name !== 'AbortError' && error.name === 'TypeError') status(false);
    throw error;
  } finally {
    if (timer !== null) clearTimeout(timer);
    if (externalSignal && externalSignal.removeEventListener && onAbort) externalSignal.removeEventListener('abort', onAbort);
  }
}
function apiPath(path, params) {
  return path + '?' + new URLSearchParams(params).toString();
}
function post(path, body) {
  return request(path, { method: 'POST', body: JSON.stringify(body) });
}
function titleKey(title) { return String(title.type) + ':' + String(title.id); }
function episodeKey(title, episode) { return titleKey(title) + (episode ? ':' + String(episode.id) : ''); }
function normalizedTitle(title) {
  if (!title || !title.id || !['movie', 'series'].includes(title.type)) return null;
  return {
    id: String(title.id), type: title.type, title: String(title.title || title.id),
    description: String(title.description || ''), poster: String(title.poster || ''), year: String(title.year || ''),
    background: String(title.background || ''), runtime: String(title.runtime || ''),
    originalLanguage: normalizeLanguage(title.originalLanguage),
    genres: Array.isArray(title.genres) ? title.genres.filter(g => typeof g === 'string') : [],
    episodes: Array.isArray(title.episodes) ? title.episodes : []
  };
}
function safeImage(url) {
  if (!url) return '';
  try {
    const parsed = new URL(url, location.origin);
    return parsed.protocol === 'https:' || (parsed.protocol === 'http:' && parsed.origin === location.origin) ? parsed.href : '';
  } catch { return ''; }
}
function loadPoster(image, src) {
  // Remote artwork must not keep the browser's page-loading indicator active.
  const load = () => { image.src = src; };
  if (document.readyState === 'complete') load();
  else window.addEventListener('load', load, { once: true });
}
function hueFor(key) {
  let hash = 0;
  for (const char of key) hash = ((hash << 5) - hash + char.charCodeAt(0)) | 0;
  return 200 + Math.abs(hash % 70);
}
function poster(title) {
  const wrap = el('span', 'poster-wrap');
  const fallback = el('span', 'poster-fallback');
  fallback.style.setProperty('--poster-hue', hueFor(titleKey(title)));
  fallback.append(icon(title.type === 'movie' ? 'film' : 'tv'));
  wrap.append(fallback);
  const src = safeImage(title.poster);
  if (src) {
    const image = el('img');
    image.alt = '';
    image.loading = 'lazy';
    image.referrerPolicy = 'no-referrer';
    image.addEventListener('error', () => image.remove(), { once: true });
    loadPoster(image, src);
    wrap.append(image);
  }
  return wrap;
}
function card(title) {
  const b = el('button', 'title-card');
  b.type = 'button';
  b.dataset.titleId = title.id;
  b.dataset.action = 'details';
  b.append(poster(title), el('span', 'card-title', title.title));
  const meta = [typeName[title.type], title.year].filter(Boolean).join(' · ');
  b.append(el('span', 'card-meta', meta));
  b.addEventListener('click', () => openDetails(title));
  return b;
}
function grid(titles) {
  const g = el('div', 'poster-grid');
  titles.forEach((title) => g.append(card(title)));
  return g;
}
function sectionHead(heading, description = '', link = null) {
  const head = el('div', 'section-head');
  const copy = el('div');
  copy.append(el('h2', '', heading));
  if (description) copy.append(el('p', '', description));
  head.append(copy);
  if (link) {
    const a = el('a', 'text-link', link.label);
    a.href = '#' + link.view;
    a.append(icon('chevron'));
    head.append(a);
  }
  return head;
}
function messageBox(kind, heading, message, actionLabel, actionFn) {
  const box = el('div', kind + '-state');
  if (kind === 'error') box.setAttribute('role', 'alert');
  if (kind === 'loading') box.setAttribute('role', 'status');
  box.append(el('strong', '', heading), el('div', '', message));
  if (actionLabel && actionFn) box.append(button(actionLabel, 'refresh', 'btn btn-secondary', 'retry', actionFn));
  return box;
}
function skeleton() {
  const g = el('div', 'poster-grid');
  g.setAttribute('aria-hidden', 'true');
  for (let i = 0; i < 6; i++) {
    const item = el('div');
    item.append(el('div', 'poster-wrap skeleton'), el('div', 'skeleton skeleton-line'));
    g.append(item);
  }
  return g;
}
function favoriteButton(title, className = 'btn btn-secondary') {
  const selected = !!favorites[titleKey(title)];
  const b = button(selected ? 'Na minha lista' : 'Minha lista', selected ? 'check' : 'plus', className, 'favorite', () => toggleFavorite(title));
  b.dataset.favoriteKey = titleKey(title);
  b.setAttribute('aria-pressed', String(selected));
  return b;
}
function toggleFavorite(title) {
  const key = titleKey(title);
  if (favorites[key]) { delete favorites[key]; notify('Removido da minha lista.'); }
  else { favorites[key] = normalizedTitle(title); notify('Adicionado à minha lista.'); }
  writeStore('favorites', favorites);
  updateListCount();
  document.querySelectorAll('[data-action="favorite"]').forEach((b) => {
    if (b.dataset.favoriteKey !== key) return;
    const selected = !!favorites[key];
    b.replaceChildren(icon(selected ? 'check' : 'plus'), el('span', '', selected ? 'Na minha lista' : 'Minha lista'));
    b.setAttribute('aria-pressed', String(selected));
  });
}
function updateListCount() {
  const count = Object.keys(favorites).length;
  $('#list-count').textContent = String(count);
  $('#list-count').hidden = !count;
}
function setFeature(title) {
  currentFeature = title || null;
  feature.replaceChildren();
  feature.append(el('div', 'feature-art'));
  const copy = el('div', 'feature-copy');
  const eyebrow = el('div', 'eyebrow');
  eyebrow.append(el('span', 'eyebrow-line'), document.createTextNode(title ? 'DESTAQUE DO CATÁLOGO' : 'CINEMA EM CASA'));
  copy.append(eyebrow, el('h1', '', title ? title.title : 'Seu catálogo no navegador'));
  const description = title ? (title.description || 'Abra o título para assistir ou salvar na sua lista.') : 'Explore filmes e séries e assista no seu navegador.';
  copy.append(el('p', 'feature-description', description));
  if (title) {
    const actions = el('div', 'feature-actions');
    actions.append(button('Ver detalhes', 'chevron', 'btn btn-primary', 'details', () => openDetails(title)), favoriteButton(title));
    copy.append(actions);
    const src = safeImage(title.poster);
    if (src) {
      const image = el('img', 'feature-poster');
      image.alt = '';
      image.referrerPolicy = 'no-referrer';
      image.addEventListener('error', () => image.remove(), { once: true });
      loadPoster(image, src);
      feature.append(image);
    }
  }
  feature.append(copy);
}
function showHeading(heading, description) {
  const h = el('div', 'page-heading');
  h.append(el('h1', '', heading));
  if (description) h.append(el('p', '', description));
  content.append(h);
}
async function catalog(type, search, page, signal) {
  const data = await request(apiPath('/api/catalog', { type, search, page }), { signal });
  return Array.isArray(data.titles) ? data.titles.map(normalizedTitle).filter(Boolean) : [];
}
function addCatalogSection({ title, description, type, search = '', link, signal, onTitles, parent = content }) {
  const section = el('section', 'catalog-section');
  section.append(sectionHead(title, description, link));
  const body = el('div');
  body.append(skeleton());
  section.append(body);
  parent.append(section);
  let page = 1;
  let all = [];
  let loading = false;
  async function load(next = false) {
    if (loading) return;
    loading = true;
    const requestedPage = next ? page + 1 : 1;
    if (!next) body.replaceChildren(skeleton());
    try {
      const titles = await catalog(type, search, requestedPage, signal);
      if (signal.aborted) return;
      const previousCount = all.length;
      if (next) {
        const keys = new Set(all.map(titleKey));
        all.push(...titles.filter((t) => !keys.has(titleKey(t))));
      } else {
        all = titles;
      }
      page = requestedPage;
      if (onTitles) onTitles(all);
      announce(title + ' · ' + all.length + ' títulos carregados.');
      body.replaceChildren();
      if (!all.length) {
        body.append(messageBox('empty', 'Nenhum título encontrado', search ? 'Tente outra busca.' : 'O catálogo não retornou títulos.'));
        return;
      }
      body.append(grid(link ? all.slice(0, 10) : all));
      if (!link && titles.length && (!next || all.length > previousCount)) {
        const more = button('Carregar mais', 'plus', 'btn btn-secondary', 'load-more', () => { more.disabled = true; load(true); });
        const row = el('div', 'action-row');
        row.append(more);
        body.append(row);
      }
    } catch (error) {
      if (signal.aborted) return;
      if (!next && onTitles) onTitles([]);
      if (next && all.length) {
        body.replaceChildren(grid(all), messageBox('error', 'Não foi possível carregar mais', error.message, 'Tentar novamente', () => load(true)));
      } else {
        body.replaceChildren(messageBox('error', 'Catálogo indisponível', error.message || 'Verifique o servidor local.', 'Tentar novamente', () => load()));
      }
    } finally { loading = false; }
  }
  load();
  return section;
}
function renderExplore(signal) {
  feature.hidden = false;
  setFeature(null);
  let movies = null;
  let series = null;
  const chooseFeature = () => {
    const pick = (movies && movies[0]) || (movies !== null && series ? series[0] : null);
    if (pick && (!currentFeature || titleKey(currentFeature) !== titleKey(pick))) setFeature(pick);
  };
  appendRecent(content);
  addCatalogSection({ title: 'Filmes em destaque', description: 'Uma seleção do catálogo de filmes.', type: 'movie', link: { label: 'Ver todos', view: 'filmes' }, signal,
    onTitles: (titles) => { movies = titles; chooseFeature(); } });
  addCatalogSection({ title: 'Séries em destaque', description: 'Encontre sua próxima série.', type: 'series', link: { label: 'Ver todas', view: 'series' }, signal,
    onTitles: (titles) => { series = titles; chooseFeature(); } });
}
function renderType(type, signal) {
  showHeading(type === 'movie' ? 'Filmes' : 'Séries', 'Explore o catálogo e abra um título para ver os detalhes.');
  addCatalogSection({ title: type === 'movie' ? 'Catálogo de filmes' : 'Catálogo de séries', type, signal });
}
function searchHash(query, type) {
  const params = new URLSearchParams({ q: query });
  if (type !== 'all') params.set('type', type);
  return '#buscar?' + params.toString();
}
function normalizeSearch(value) {
  return value.trim().replace(/\s+/gu, ' ');
}
function renderSearch(query, type, signal) {
  showHeading('Resultados da busca', 'Resultados para “' + query + '”.');
  const filters = el('div', 'search-filters');
  filters.setAttribute('role', 'group');
  filters.setAttribute('aria-label', 'Tipo de resultado');
  filters.append(el('span', 'search-filters-label', 'Tipo de resultado'));
  const state = { query, type, signal, buttons: new Map(), slots: new Map(), loaded: new Set() };
  searchResults = state;
  for (const option of searchTypes) {
    const b = el('button', 'search-filter', option.label);
    b.type = 'button';
    b.dataset.searchType = option.value;
    b.addEventListener('click', () => changeSearchType(option.value, b));
    filters.append(b);
    state.buttons.set(option.value, b);
  }
  content.append(filters);
  // Keep the result sections in catalog order even when a filter loads one later.
  for (const resultType of ['movie', 'series']) {
    const slot = el('div', 'search-results-group');
    slot.hidden = true;
    state.slots.set(resultType, slot);
    content.append(slot);
  }
  showSearchType(state, type);
}
function showSearchType(state, type) {
  state.type = type;
  for (const [value, b] of state.buttons) b.setAttribute('aria-pressed', String(value === type));
  for (const [resultType, slot] of state.slots) {
    const visible = type === 'all' || type === resultType;
    slot.hidden = !visible;
    if (visible && !state.loaded.has(resultType)) {
      state.loaded.add(resultType);
      addCatalogSection({
        title: resultType === 'movie' ? 'Filmes' : 'Séries',
        type: resultType, search: state.query, signal: state.signal, parent: slot
      });
    }
  }
}
function changeSearchType(type, button) {
  if (!searchResults || currentView !== 'buscar' || selectedSearchType === type || searchComposing) return;
  const query = normalizeSearch(searchInput.value);
  if (!query) { runSearch(); return; }
  const hadFocus = document.activeElement === button;
  const hash = searchHash(query, type);
  if (location.hash !== hash) history.pushState(null, '', hash);
  route({ preserveSearchInput: true });
  // Changing the query at the same time may have replaced the filter buttons.
  if (hadFocus && searchResults) {
    const selected = searchResults.buttons.get(type);
    if (selected) selected.focus({ preventScroll: true });
  }
}
function renderList() {
  showHeading('Minha lista', 'Títulos salvos neste navegador.');
  const saved = Object.values(favorites).map(normalizedTitle).filter(Boolean);
  if (saved.length) content.append(grid(saved));
  else content.append(messageBox('empty', 'Sua lista está vazia', 'Abra um título e selecione Minha lista para salvá-lo.', 'Explorar catálogo', () => { location.hash = 'explorar'; }));
  appendRecent(content);
}
function appendRecent(parent) {
  const recent = Object.values(progress).filter((entry) => entry && normalizedTitle(entry.title) && Number(entry.position) > 5)
    .sort((a, b) => Number(b.updated || 0) - Number(a.updated || 0));
  if (recent.length) {
    const section = el('section', 'catalog-section');
    section.append(sectionHead('Continuar assistindo', 'Retome um título a partir da posição salva.'));
    const g = el('div', 'poster-grid');
    recent.forEach((entry) => {
      const title = normalizedTitle(entry.title);
      const b = card(title);
      b.addEventListener('click', (event) => {
        event.stopImmediatePropagation();
        openDetails(title, entry.episode || null);
      }, true);
      g.append(b);
    });
    section.append(g);
    parent.append(section);
  }
}
function renderOpen() {
  showHeading('Abrir mídia', 'Reproduza um arquivo do dispositivo, um endereço de vídeo ou um magnet.');
  const panel = el('div', 'empty-state');
  const form = el('form');
  const group = el('div', 'field-group');
  const label = el('label', '', 'Endereço de mídia');
  label.htmlFor = 'media-url';
  const input = el('input');
  input.id = 'media-url';
  input.type = 'text';
  input.placeholder = 'https://… ou magnet:?xt=…';
  input.autocomplete = 'off';
  group.append(label, input);
  const submit = button('Reproduzir', 'play', 'btn btn-primary', 'open-url', () => {});
  submit.type = 'submit';
  const row = el('div', 'action-row');
  row.append(submit);
  form.append(group, row);
  form.addEventListener('submit', (event) => {
    event.preventDefault();
    const value = input.value.trim();
    if (/^magnet:/i.test(value)) { registerMagnet(value); return; }
    try {
      const url = new URL(value);
      if (!['http:', 'https:'].includes(url.protocol)) throw new Error();
      openDirect(url.href, 'Mídia por endereço');
    } catch { notify('Informe um endereço HTTP(S) ou um magnet válido.'); }
  });
  const fileGroup = el('div', 'field-group');
  const fileLabel = el('label', '', 'Arquivo neste dispositivo');
  fileLabel.htmlFor = 'media-file';
  const file = el('input');
  file.id = 'media-file';
  file.type = 'file';
  file.accept = 'video/*,audio/*';
  file.addEventListener('change', () => {
    if (!file.files || !file.files[0]) return;
    const selected = file.files[0];
    openDirect(URL.createObjectURL(selected), selected.name, true);
    file.value = '';
  });
  fileGroup.append(fileLabel, file);
  panel.append(form, fileGroup, el('p', 'help-text', 'O arquivo local é aberto diretamente no navegador. A reprodução depende dos formatos suportados pelo seu navegador.'));
  content.append(panel);
}
function registerMagnet(locationValue) {
  startPlayback('Mídia magnet', null, {
    resolveSource: async signal => {
      const result = await request('/api/sources', {
        method: 'POST', body: JSON.stringify({ location: locationValue }), signal
      });
      if (!result.sourceId) throw playbackFailure('internal');
      return [{ id: result.sourceId }];
    }
  });
}
function cancelScheduledSearch() {
  clearTimeout(searchTimer);
  searchTimer = null;
}
function route({ preserveSearchInput = false } = {}) {
  cancelScheduledSearch();
  const raw = location.hash.slice(1) || 'explorar';
  const [name, queryString = ''] = raw.split('?');
  const view = Object.prototype.hasOwnProperty.call(views, name) ? name : 'explorar';
  const params = new URLSearchParams(queryString);
  const rawQuery = params.get('q') || '';
  const query = normalizeSearch(rawQuery);
  const type = searchTypes.some(option => option.value === params.get('type')) ? params.get('type') : 'all';
  if (view === 'buscar' && query && (rawQuery !== query || (params.has('type') && type === 'all'))) {
    history.replaceState(history.state, '', searchHash(query, type));
  }
  const reuseSearch = view === 'buscar' && query && searchResults && searchResults.query === query && routeController && !routeController.signal.aborted;
  if (!reuseSearch) {
    if (routeController) routeController.abort();
    routeController = createAbortController();
    searchResults = null;
  }
  if (view === 'buscar') selectedSearchType = type;
  else if (!preserveSearchInput) selectedSearchType = 'all';
  currentView = view;
  if (!reuseSearch) announce('');
  $('#breadcrumb-current').textContent = views[view];
  document.querySelectorAll('[data-view]').forEach((a) => {
    if (a.dataset.view === view) a.setAttribute('aria-current', 'page');
    else a.removeAttribute('aria-current');
  });
  // Search results can update while the user is still editing. Reassigning
  // the input here would remove trailing spaces and move the caret.
  if (!preserveSearchInput) {
    searchComposing = false;
    const value = view === 'buscar' ? query : '';
    if (searchInput.value !== value) searchInput.value = value;
  }
  feature.hidden = view !== 'explorar';
  $('#adaptive-card').hidden = view !== 'explorar';
  if (reuseSearch) {
    showSearchType(searchResults, type);
    return;
  }
  content.replaceChildren();
  const signal = routeController.signal;
  if (view === 'explorar') renderExplore(signal);
  else if (view === 'filmes') renderType('movie', signal);
  else if (view === 'series') renderType('series', signal);
  else if (view === 'buscar' && query) renderSearch(query, type, signal);
  else if (view === 'lista') renderList();
  else if (view === 'abrir') renderOpen();
  else if (view === 'configuracoes') renderPlaybackSettings();
  else renderExplore(signal);
}
function runSearch() {
  cancelScheduledSearch();
  const query = normalizeSearch(searchInput.value);
  if (query) {
    const newSearch = currentView !== 'buscar';
    if (newSearch) previousSearchView = currentView;
    const hash = searchHash(query, selectedSearchType);
    if (location.hash !== hash || currentView !== 'buscar') {
      if (newSearch) history.pushState(null, '', hash);
      else history.replaceState(null, '', hash);
      route({ preserveSearchInput: true });
    }
  } else {
    if (currentView === 'buscar') {
      history.replaceState(null, '', '#' + (previousSearchView === 'buscar' ? 'explorar' : previousSearchView));
      route({ preserveSearchInput: true });
    }
  }
}
function scheduleSearch() {
  cancelScheduledSearch();
  const hashWhenScheduled = location.hash;
  searchTimer = setTimeout(() => {
    searchTimer = null;
    // A navigation may have started before its hashchange event is delivered.
    if (!searchComposing && location.hash === hashWhenScheduled) runSearch();
  }, 350);
}
searchInput.addEventListener('compositionstart', () => {
  searchComposing = true;
  cancelScheduledSearch();
});
searchInput.addEventListener('compositionend', () => {
  searchComposing = false;
  scheduleSearch();
});
searchInput.addEventListener('input', (event) => {
  if (searchComposing || event.isComposing) {
    cancelScheduledSearch();
    return;
  }
  scheduleSearch();
});
$('#search-form').addEventListener('submit', (event) => {
  event.preventDefault();
  if (!searchComposing) runSearch();
});
$('.skip-link').addEventListener('click', (event) => {
  event.preventDefault();
  $('#content').focus();
});
document.addEventListener('keydown', (event) => {
  if (event.key === '/' && !dialog.open && !['INPUT', 'TEXTAREA', 'SELECT'].includes((document.activeElement && document.activeElement.tagName)) && !event.ctrlKey && !event.metaKey && !event.altKey) {
    event.preventDefault();
    searchInput.focus();
  }
});

function stopPlayback(identifier, keepalive = false) {
  if (!identifier || (!identifier.sessionId && !identifier.attemptId)) return;
  const body = JSON.stringify(identifier);
  // Stopping must remain independent of the preparation signal, which is already aborted.
  fetch('/api/stop', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body, keepalive })
    .catch(() => {});
}
function cleanupPlayback(keepalive = false) {
  if (playbackController) playbackController.abort();
  playbackController = null;
  if (activeVideo) {
    const video = activeVideo;
    activeVideo = null;
    if (video.clearBufferTimer) video.clearBufferTimer();
    if (video.savePosition) video.savePosition();
    video.pause();
    video.removeAttribute('src');
    video.load();
  }
  if (activeSession) { stopPlayback({ sessionId: activeSession }, keepalive); activeSession = null; }
  if (activeAttempt) { stopPlayback({ attemptId: activeAttempt }, keepalive); activeAttempt = null; }
  if (objectUrl) { URL.revokeObjectURL(objectUrl); objectUrl = null; }
}
function beginModal(kind) {
  dialog.classList.remove('is-preparing');
  modalGeneration++;
  adaptiveDetailRefresh = null;
  if (optionsController) optionsController.abort();
  if (detailsController) { detailsController.abort(); detailsController = null; }
  dialog.classList.toggle('title-page', ['details', 'player'].includes(kind));
  if (kind === 'player') {
    dialog.removeAttribute('aria-labelledby');
    dialog.setAttribute('aria-label', 'Player de vídeo');
  } else {
    dialog.removeAttribute('aria-label');
    dialog.setAttribute('aria-labelledby', 'dialog-title');
  }
  playerClose = null;
  cleanupPlayback();
  dialogContent.replaceChildren();
  dialog.dataset.kind = kind;
  const close = button('Fechar', null, 'dialog-close', 'close', () => {
    if (kind === 'player' && playerClose) playerClose();
    else dialog.close();
  });
  close.replaceChildren(icon('close'));
  close.setAttribute('aria-label', 'Fechar');
  dialogContent.append(close);
  if (!dialog.open) dialog.showModal();
  dialog.scrollTop = 0;
  const generation = modalGeneration;
  Promise.resolve().then(() => {
    if (generation === modalGeneration && dialog.open) {
      const heading = dialogContent.querySelector('#dialog-title');
      if (heading) heading.focus({ preventScroll: true });
    }
  });
}
function heading(text, className = 'dialog-heading') {
  const h = el('h2', className, text);
  h.id = 'dialog-title';
  h.tabIndex = -1;
  return h;
}
function streamQuality(stream) {
  const quality = /(?:^|[^a-z0-9])(4320p?|2160p?|1440p?|1080p?|720p?|480p?|360p?|8k|4k|2k)(?![a-z0-9])/i;
  const match = String(stream.filename || '').match(quality) || String(stream.label || '').match(quality);
  if (!match) return '';
  const key = match[1].toLowerCase().replace(/p$/, '');
  return ({ '8k': '4320', '4k': '2160', '2k': '1440' })[key] || key;
}

// Provider language tags use BCP 47. Accept underscores from older catalogs too.
function normalizeLanguage(value) {
  if (typeof value !== 'string') return '';
  const tag = value.trim().replace(/_/g, '-');
  if (!/^[a-z]{2,3}(?:-[a-z]{4})?(?:-(?:[a-z]{2}|\d{3}))?$/i.test(tag)) return '';
  if (/^(?:und|unk|mul|zxx)(?:-|$)/i.test(tag)) return '';
  const parts = tag.split('-');
  return [parts[0].toLowerCase(), ...parts.slice(1).map(part =>
    part.length === 4 ? part[0].toUpperCase() + part.slice(1).toLowerCase() : part.toUpperCase())].join('-');
}
function languageBase(value) { return normalizeLanguage(value).split('-')[0]; }
function languageMatch(languages, target) {
  const normalized = normalizeLanguage(target);
  if (!normalized) return 2;
  if (languages.includes(normalized)) return 0;
  return languages.some(language => languageBase(language) === languageBase(normalized)) ? 1 : 2;
}
function preferredAudioValue() {
  const saved = normalizeLanguage(preferences.preferredAudio);
  if (saved) return saved;
  const browser = typeof navigator === 'undefined' ? [] : (navigator.languages || []).concat(navigator.language || []);
  return browser.map(normalizeLanguage).find(Boolean) || 'pt-BR';
}
function languageLabel(tag) {
  const names = { 'pt-BR': 'Português (Brasil)', 'pt-PT': 'Português (Portugal)', en: 'Inglês' };
  if (names[tag]) return names[tag];
  try {
    if (typeof Intl.DisplayNames === 'function') {
      const name = new Intl.DisplayNames('pt-BR', { type: 'language' }).of(tag);
      if (name) return name[0].toUpperCase() + name.slice(1);
    }
  } catch { /* Display the language tag if localized names are unavailable. */ }
  return tag;
}
function streamLanguages(values) {
  return Array.isArray(values) ? [...new Set(values.map(normalizeLanguage).filter(Boolean))] : [];
}

function episodeControls(title, preferred, container, selectEpisode) {
  const episodes = title.episodes.filter(ep => ep && ep.id)
    .sort((a, b) => a.season - b.season || a.number - b.number);
  if (!episodes.length) {
    container.append(el('p', 'help-text', 'Nenhum episódio disponível.'));
    return;
  }
  const first = episodes.find(ep => preferred && ep.id === preferred.id) ||
    episodes.find(ep => ep.season > 0 && ep.number > 0) || episodes[0];
  const season = el('select');
  season.id = 'season-select';
  season.setAttribute('aria-label', 'Temporada');
  const episode = el('select');
  episode.id = 'episode-select';
  episode.setAttribute('aria-label', 'Episódio');
  for (const n of new Set(episodes.map(ep => ep.season))) {
    season.add(new Option(n ? 'Temporada ' + n : 'Especiais', n));
  }
  function changeEpisode() {
    selectEpisode(episodes.find(ep => ep.id === episode.value));
  }
  function changeSeason() {
    episode.replaceChildren();
    for (const ep of episodes.filter(ep => String(ep.season) === season.value)) {
      episode.add(new Option('E' + String(ep.number).padStart(2, '0') + (ep.title ? ' · ' + ep.title : ''), ep.id));
    }
  }
  season.value = String(first.season);
  changeSeason();
  episode.value = first.id;
  season.addEventListener('change', () => { changeSeason(); changeEpisode(); });
  episode.addEventListener('change', changeEpisode);
  container.replaceChildren(season, episode);
  selectEpisode(first);
}

function openDetails(rawTitle, preferredEpisode = null, showAlternatives = false, preferredQuality = '') {
  const title = normalizedTitle(rawTitle);
  if (!title) return;
  if (!dialog.open && !(history.state && history.state.popcornTitle)) {
    history.pushState({ popcornTitle: { ...title, episodes: [] }, preferredEpisode }, '');
  }
  beginModal('details');
  const generation = modalGeneration;
  const current = () => generation === modalGeneration && dialog.open;
  const close = dialogContent.querySelector('.dialog-close');
  close.replaceChildren(icon('back'));
  close.setAttribute('aria-label', 'Voltar ao catálogo');
  const nav = el('div', 'title-nav');
  nav.append(close, favoriteButton(title, 'btn save-title'));
  const art = el('div', 'title-art');
  art.setAttribute('aria-hidden', 'true');
  const info = el('div', 'title-info');
  const meta = el('div', 'title-meta');
  const name = heading(title.title, 'title-name');
  const genres = el('p', 'title-genres');
  const synopsis = el('section', 'synopsis');
  const summary = el('p');
  synopsis.append(el('h3', '', 'Sinopse'), summary);
  const episodes = el('div', 'episode-controls');
  const actions = el('div', 'watch-actions');
  const play = button('Assistir', 'play', 'btn btn-primary', 'play', () => watch());
  const quality = el('select');
  quality.id = 'quality-select';
  quality.setAttribute('aria-label', 'Resolução do vídeo');
  const qualityControl = el('label', 'quality-control');
  qualityControl.append(el('span', '', 'Resolução'), quality, icon('chevron'));
  const qualityGroup = el('div', 'quality-group');
  const infoButton = button('Como a resolução é escolhida', 'info', 'quality-info', 'resolution-info',
    () => {
      const selected = validHeight(selectedQuality);
      if (selected && warningCeiling !== null && selected > warningCeiling) {
        openResolutionWarning(selected, warningCeiling, infoButton);
      } else {
        openExplanation(() => [automaticDecision, loaded || [], decisionFailed], infoButton);
      }
    });
  infoButton.setAttribute('aria-label', 'Como a resolução é escolhida');
  infoButton.replaceChildren(icon('info'));
  qualityGroup.append(qualityControl, infoButton);
  const audio = el('select');
  audio.id = 'preferred-audio';
  audio.setAttribute('aria-label', 'Áudio preferido');
  const audioControl = el('label', 'quality-control');
  audioControl.append(el('span', '', 'Áudio preferido'), audio, icon('chevron'));
  const settings = el('div', 'watch-settings');
  settings.append(qualityGroup, audioControl);
  const resolutionSummary = el('p', 'resolution-summary', 'Áudio e disponibilidade em avaliação');
  resolutionSummary.setAttribute('role', 'status');
  actions.append(play, settings);
  const feedback = el('div', 'watch-feedback');
  feedback.setAttribute('role', 'status');
  const alternatives = el('details', 'versions');
  const list = el('div', 'option-list');
  const toggle = el('summary', '', 'Outras versões');
  toggle.append(icon('chevron'));
  alternatives.append(toggle, list);
  alternatives.hidden = true;
  alternatives.open = showAlternatives;
  info.append(meta, name, genres, episodes, actions, resolutionSummary, feedback, synopsis, alternatives);
  dialogContent.append(art, nav, info);
  let selectedEpisode = preferredEpisode;
  let loaded = null;
  let selectedQuality = '';
  let initialQuality = preferredQuality || '';
  let automaticDecision = null;
  let warningCeiling = null;
  let decisionFailed = false;
  let decisionGeneration = 0;
  let decisionKey = '';
  let detailsSettled = false;
  let detailsPromise;
  function paintResolutionInfo() {
    const selected = validHeight(selectedQuality);
    const warning = selected !== null && warningCeiling !== null && selected > warningCeiling;
    infoButton.classList.toggle('warning', warning);
    const label = warning ? 'Aviso sobre a resolução escolhida' : 'Como a resolução é escolhida';
    infoButton.setAttribute('aria-label', label);
    infoButton.title = label;
    infoButton.replaceChildren(icon(warning ? 'warning' : 'info'));
  }
  const detailRequest = createAbortController();
  detailsController = detailRequest;
  const closeDetails = () => detailRequest.abort();
  dialog.addEventListener('close', closeDetails, { once: true });
  detailRequest.signal.addEventListener('abort', () => dialog.removeEventListener('close', closeDetails), { once: true });
  function rememberDetails(showVersions = false) {
    if (!history.state || !history.state.popcornTitle || history.state.popcornPlayer ||
        titleKey(history.state.popcornTitle) !== titleKey(title)) return;
    history.replaceState({ ...history.state, popcornTitle: { ...title, episodes: [] },
      preferredEpisode: selectedEpisode || null, preferredQuality: selectedQuality, showAlternatives: showVersions }, '');
  }
  function paintAudioChoices() {
    const saved = normalizeLanguage(preferences.preferredAudio);
    const tags = new Set(['pt-BR', 'pt-PT', 'en']);
    if (saved) tags.add(saved);
    if (title.originalLanguage) tags.add(title.originalLanguage);
    for (const stream of loaded || []) {
      for (const tag of streamLanguages(stream.audioLanguages).concat(streamLanguages(stream.languageHints))) tags.add(tag);
    }
    audio.replaceChildren(new Option('Seguir navegador', ''));
    for (const tag of tags) audio.add(new Option(languageLabel(tag), tag));
    audio.value = saved;
  }
  function renderVersionList() {
    list.replaceChildren();
    if (!alternatives.open) return;
    // Include every version, even outside the automatic ceiling, in one global
    // seeder order. Explicit choices are still checked before playback.
    const versions = rankVersionSources(loaded || [], title.originalLanguage);
    versions.forEach((stream, index) => {
      const option = button('', null, 'option source-option', 'version', () => watch(stream));
      option.dataset.sourceId = stream.id;
      const copy = el('span', 'source-copy');
      copy.append(el('strong', '', stream.label || 'Versão ' + (index + 1)));
      copy.append(el('small', '', streamDescription(stream)));
      option.replaceChildren(copy, icon('play'));
      list.append(option);
    });
  }
  alternatives.addEventListener('toggle', renderVersionList);
  function refreshRecommendation() {
    if (!loaded || !current()) return;
    const streams = loaded.slice();
    const selected = validHeight(selectedQuality);
    const key = JSON.stringify([streams.map(stream => stream.id), adaptiveProfile(title.originalLanguage, selected)]);
    if (key === decisionKey) return;
    decisionKey = key;
    const generation = ++decisionGeneration;
    const signal = optionsController && optionsController.signal;
    automaticDecision = null;
    decisionFailed = false;
    resolutionSummary.textContent = 'Áudio e disponibilidade em avaliação';
    const automatic = adaptiveDecision(streams, title.originalLanguage, null, signal);
    const actual = selected ? adaptiveDecision(streams, title.originalLanguage, selected, signal) : automatic;
    Promise.all([automatic, actual]).then(([auto, choice]) => {
      if (!current() || generation !== decisionGeneration || (signal && signal.aborted)) return;
      automaticDecision = auto;
      warningCeiling = Number.isInteger(auto.warningCeiling) && auto.warningCeiling >= 0 ? auto.warningCeiling : null;
      paintResolutionInfo();
      if (adaptiveExplanationUpdate) adaptiveExplanationUpdate();
      const autoHeight = validHeight(auto.height);
      const automaticOption = quality.querySelector('option');
      if (automaticOption) automaticOption.textContent = autoHeight ? 'Automática · ' + heightLabel(autoHeight) : 'Automática';
      const chosen = streams.find(stream => stream.id === choice.sourceId);
      resolutionSummary.textContent = chosen
        ? audioAvailability(chosen)
        : 'Nenhuma fonte compatível com pelo menos 20 seeders para esta seleção.';
      alternatives.hidden = !streams.length;
      renderVersionList();
    }).catch(() => {
      if (!current() || generation !== decisionGeneration || (signal && signal.aborted)) return;
      decisionKey = '';
      decisionFailed = true;
      if (adaptiveExplanationUpdate) adaptiveExplanationUpdate();
      resolutionSummary.textContent = 'Não foi possível avaliar a resolução. Tente novamente ao assistir.';
      alternatives.hidden = !streams.length;
      renderVersionList();
    });
  }
  adaptiveDetailRefresh = refreshRecommendation;
  function renderOptions() {
    paintAudioChoices();
    if (!loaded) return;
    quality.replaceChildren(new Option('Automática · avaliando', ''));
    const resolutions = [...new Set(loaded.map(streamQuality).filter(Boolean))].sort((a, b) => b - a);
    for (const resolution of resolutions) {
      quality.add(new Option(heightLabel(Number(resolution)), resolution));
    }
    if (selectedQuality && resolutions.includes(selectedQuality)) quality.value = selectedQuality;
    else if (selectedQuality) {
      const unavailable = new Option(selectedQuality + 'p indisponível', selectedQuality);
      unavailable.disabled = true;
      quality.add(unavailable);
      quality.value = selectedQuality;
      feedback.replaceChildren(messageBox('error', 'Resolução indisponível',
        heightLabel(Number(selectedQuality)) + ' não está disponível. Escolha outra opção ou volte ao automático.'));
      alternatives.open = true;
    }
    quality.disabled = !resolutions.length && !selectedQuality;
    alternatives.hidden = !loaded.length;
    renderVersionList();
    refreshRecommendation();
    if (showAlternatives && !alternatives.hidden) toggle.scrollIntoView({ block: 'nearest' });
  }
  audio.addEventListener('change', () => {
    preferences = { ...preferences, preferredAudio: normalizeLanguage(audio.value) };
    writeStore('preferences', preferences);
    renderOptions();
  });
  quality.addEventListener('change', () => {
    selectedQuality = quality.value;
    paintResolutionInfo();
    preferences = { ...preferences, titleHeights: { ...(preferences.titleHeights || {}),
      [episodeKey(title, selectedEpisode)]: validHeight(selectedQuality) || 0 } };
    writeStore('preferences', preferences);
    feedback.replaceChildren();
    rememberDetails();
    refreshRecommendation();
  });
  function paintTitle() {
    const src = safeImage(title.background) || safeImage(title.poster);
    if (src && art.dataset.src !== src) {
      art.dataset.src = src;
      const image = el('img');
      image.alt = '';
      image.referrerPolicy = 'no-referrer';
      image.addEventListener('load', () => {
        if (current() && art.dataset.src === src) art.replaceChildren(image);
      }, { once: true });
      loadPoster(image, src);
    }
    meta.replaceChildren(icon(title.type === 'movie' ? 'film' : 'tv'),
      document.createTextNode([typeName[title.type], title.year, title.runtime].filter(Boolean).join('  ·  ')));
    name.textContent = title.title;
    genres.textContent = title.genres.slice(0, 3).join('  ·  ');
    summary.textContent = title.description;
    synopsis.hidden = !title.description;
  }
  function watch(stream) {
    if (!current() || play.disabled) return;
    const episode = selectedEpisode;
    const resolution = selectedQuality;
    const available = loaded && loaded.slice();
    if (!stream && available && resolution && !available.some(item => streamQuality(item) === resolution)) {
      alternatives.open = true;
      toggle.scrollIntoView({ block: 'nearest' });
      return;
    }
    const waitForLanguage = !title.originalLanguage && !detailsSettled;
    async function originalForPlayback(signal) {
      if (!waitForLanguage) return title.originalLanguage;
      let timer;
      let cancel;
      const limit = new Promise(resolve => {
        cancel = () => resolve('');
        if (signal.aborted) cancel();
        else signal.addEventListener('abort', cancel);
        timer = setTimeout(cancel, 1500);
      });
      try {
        const full = await Promise.race([detailsPromise, limit]);
        return (full && full.originalLanguage) || title.originalLanguage || '';
      } finally {
        clearTimeout(timer);
        signal.removeEventListener('abort', cancel);
        if (!detailsSettled) detailRequest.abort();
      }
    }
    // Keep the original-language request alive during preparation when needed.
    if (waitForLanguage && detailsController === detailRequest) detailsController = null;
    const options = { quality: stream ? streamQuality(stream) : resolution, resolveSource: async signal => {
      const streamsRequest = stream ? Promise.resolve([stream]) : available ? Promise.resolve(available) :
        request(apiPath('/api/streams', { type: title.type, id: (episode && episode.id) || title.id }),
          { signal, playback: true }).then(data =>
          (Array.isArray(data.streams) ? data.streams : []).filter(item => item && item.id));
      const [streams, original] = await Promise.all([streamsRequest, originalForPlayback(signal)]);
      const override = stream ? validHeight(streamQuality(stream)) : validHeight(resolution);
      const decision = await adaptiveDecision(streams, original, override, signal);
      // An explicitly clicked version may have few or unknown seeders.
      // The shared policy checks technical compatibility independently of availability.
      const eligible = stream
        ? (decision.compatibleIds.includes(stream.id) ? [stream] : [])
        : playbackChoices(decisionStreams(streams, decision), resolution);
      if (!eligible.length) throw playbackFailure('unavailable');
      return eligible;
    } };
    rememberDetails(!!stream);
    startPlayback(title, episode, options);
  }
  async function loadOptions(episode) {
    if (optionsController) optionsController.abort();
    optionsController = createAbortController();
    const { signal } = optionsController;
    selectedEpisode = episode;
    const saved = (preferences.titleHeights || {})[episodeKey(title, episode)];
    selectedQuality = initialQuality || (saved === 0 ? '' : validHeight(saved) || defaultHeight() || '');
    selectedQuality = selectedQuality ? String(selectedQuality) : '';
    paintResolutionInfo();
    initialQuality = '';
    loaded = null;
    automaticDecision = null;
    decisionFailed = false;
    decisionGeneration++;
    decisionKey = '';
    resolutionSummary.textContent = 'Áudio e disponibilidade em avaliação';
    rememberDetails();
    play.disabled = false;
    const resume = (progress[episodeKey(title, episode)] || {}).position > 5;
    const label = resume ? 'Continuar' : 'Assistir';
    play.querySelector('span').textContent = label;
    quality.replaceChildren(new Option('Automática · avaliando', ''));
    quality.disabled = true;
    qualityControl.hidden = false;
    alternatives.hidden = true;
    list.replaceChildren();
    feedback.replaceChildren();
    try {
      const data = await request(apiPath('/api/streams', { type: title.type, id: (episode && episode.id) || title.id }), { signal });
      if (!current() || signal.aborted) return;
      loaded = (Array.isArray(data.streams) ? data.streams : []).filter(stream => stream && stream.id);
      if (!loaded.length) throw new Error('Nenhuma opção de vídeo disponível agora.');
      play.disabled = false;
      play.querySelector('span').textContent = label;
      renderOptions();
    } catch (error) {
      if (!current() || signal.aborted) return;
      play.disabled = true;
      play.querySelector('span').textContent = label;
      qualityControl.hidden = true;
      feedback.replaceChildren(messageBox('error', 'Vídeo indisponível',
        loaded && loaded.length === 0 ? error.message : 'Não foi possível carregar as opções de vídeo.',
        'Tentar novamente', () => loadOptions(episode)));
    }
  }
  paintTitle();
  paintAudioChoices();
  let episodesShown = false;
  if (title.type === 'movie') loadOptions(null);
  else if (title.episodes.length) showEpisodes();
  else {
    actions.hidden = true;
    episodes.textContent = 'Carregando episódios…';
  }
  function showEpisodes() {
    episodesShown = true;
    episodes.replaceChildren();
    episodeControls(title, selectedEpisode, episodes, episode => {
      actions.hidden = false;
      loadOptions(episode);
    });
  }
  detailsPromise = request(apiPath('/api/details', { type: title.type, id: title.id }), { signal: detailRequest.signal }).then(data => {
    const full = normalizedTitle(data.title);
    if (!full || titleKey(full) !== titleKey(title)) throw new Error('Detalhes indisponíveis.');
    return full;
  }).catch(() => null).then(full => {
    detailsSettled = true;
    if (detailsController === detailRequest) detailsController = null;
    detailRequest.abort();
    if (!current()) return full;
    if (!full) {
      if (title.type === 'series' && !episodesShown) {
        episodes.replaceChildren(messageBox('error', 'Episódios indisponíveis', 'Não foi possível carregar a série.',
          'Tentar novamente', () => openDetails(title, selectedEpisode)));
      }
      return null;
    }
    for (const key of ['title', 'year', 'description', 'poster', 'background', 'runtime']) {
      if (full[key]) title[key] = full[key];
    }
    if (full.originalLanguage) title.originalLanguage = full.originalLanguage;
    if (full.genres.length) title.genres = full.genres;
    const previousEpisodes = title.episodes.map(episode => episode.id).join('|');
    if (full.episodes.length) title.episodes = full.episodes;
    paintTitle();
    paintAudioChoices();
    if (loaded) renderOptions();
    rememberDetails();
    if (title.type === 'series' && (!episodesShown ||
        previousEpisodes !== title.episodes.map(episode => episode.id).join('|'))) showEpisodes();
    return full;
  });
}
function streamFormat(stream) {
  const filename = String(stream.filename || '');
  const text = filename + ' ' + String(stream.label || '');
  const token = pattern => new RegExp('(?:^|[^a-z0-9])(?:' + pattern + ')(?![a-z])', 'i').test(text);
  const match = filename.match(/\.(mp4|m4v|mkv|webm|mov|avi|m2?ts)(?:$|[?#])/i);
  const extension = match ? match[1].toLowerCase() : '';
  const container = extension || (token('mp4|m4v') ? 'mp4' : token('mkv|matroska') ? 'mkv' : token('webm') ? 'webm' : '');
  const video = token('h[ ._-]?265|x[ ._-]?265|hevc|hvc1|hev1') ? 'hevc'
    : token('h[ ._-]?264|x[ ._-]?264|avc1?|avc') ? 'h264'
      : token('av1|av01') ? 'av1' : token('vp9|vp09') ? 'vp9' : '';
  const audio = token('e[ ._-]?ac[ ._-]?3|ddp|dd\\+') ? 'eac3'
    : token('ac[ ._-]?3|dd5') ? 'ac3' : token('dts') ? 'dts'
      : token('truehd') ? 'truehd' : token('aac|mp4a') ? 'aac'
        : token('opus') ? 'opus' : token('flac') ? 'flac' : token('mp3') ? 'mp3' : '';
  return { container: container === 'm4v' ? 'mp4' : container, video, audio,
    tenBit: token('10[ ._-]?bit|hi10p|yuv420p10') };
}
function browserCanPlay(type) {
  if (!browserCanPlay.cache) browserCanPlay.cache = new Map();
  if (!browserCanPlay.cache.has(type)) {
    let supported = null;
    try {
      if (!browserCanPlay.probe) browserCanPlay.probe = document.createElement('video');
      if (typeof browserCanPlay.probe.canPlayType === 'function') supported = !!browserCanPlay.probe.canPlayType(type);
    } catch { /* Treat unavailable capability information as unknown. */ }
    browserCanPlay.cache.set(type, supported);
  }
  return browserCanPlay.cache.get(type);
}
function streamRank(stream, canPlay = browserCanPlay) {
  const { container, video, audio, tenBit } = streamFormat(stream);
  if (!container) return video === 'h264' && !tenBit ? 35 : 25;
  const mime = { mp4: ['video/mp4'], webm: ['video/webm'], mkv: ['video/x-matroska', 'video/matroska'],
    mov: ['video/quicktime'] }[container];
  if (!mime) return 0;
  const codecs = { h264: 'avc1.42E01E', hevc: 'hvc1.1.6.L93.B0', av1: 'av01.0.05M.08', vp9: 'vp09.00.10.08',
    aac: 'mp4a.40.2', ac3: 'ac-3', eac3: 'ec-3', dts: 'dtsc', truehd: 'mlpa', opus: 'opus', flac: 'fLaC', mp3: 'mp3' };
  const codecList = [codecs[video], codecs[audio]].filter(Boolean).join(', ');
  const support = mime.map(type => {
    try { return canPlay(codecList ? type + '; codecs="' + codecList + '"' : type); }
    catch { return null; }
  });
  const supported = support.some(value => !!value);
  if (!supported && support.some(value => value == null)) return video === 'h264' && !tenBit ? 35 : 25;
  if (!supported || tenBit) return container === 'mp4' ? 10 : 0;
  return ({ mp4: 100, webm: 85, mkv: 60, mov: 55 }[container] || 0)
    + (video ? 8 : 0) + (audio === 'aac' || audio === 'opus' ? 5 : 0);
}
function playbackChoices(streams, resolution = '') {
  // Preserve the shared policy's order for the first attempt and retries.
  const ranked = streams.filter(stream => enoughSeeders(stream) &&
    (!resolution || streamQuality(stream) === resolution));
  const choices = [];
  for (const stream of ranked) {
    if (choices.length >= 3) break;
    if (stream.id && !choices.some(choice => choice.id === stream.id)) choices.push(stream);
  }
  return choices;
}
function compatibilityNote(stream) {
  const { container, video, audio, tenBit } = streamFormat(stream);
  if (container === 'mp4' && video === 'h264' && audio === 'aac' && !tenBit && streamRank(stream) >= 100) {
    return 'MP4 / H.264 / AAC · provável compatibilidade';
  }
  if (streamRank(stream) <= 10) return 'Provável incompatibilidade no navegador';
  if (container === 'mp4') return 'MP4 · suporte depende do codec';
  return streamRank(stream) >= 55 ? 'Provável compatibilidade' : 'Compatibilidade incerta';
}
function streamDescription(stream) {
  const height = streamQuality(stream);
  const announced = stream.audioEvidence === 'unknown' ? [] : streamLanguages(stream.audioLanguages);
  const hints = announced.length ? [] : streamLanguages(stream.languageHints);
  const audio = announced.length ? 'Áudio anunciado · ' + announced.map(languageLabel).join(', ')
    : hints.length ? 'Possível idioma · ' + hints.map(languageLabel).join(', ') : 'Áudio desconhecido';
  const count = seedCount(stream);
  const availability = seedAvailability(stream) +
    (count < 0 || count < 20 ? ' · fora da seleção automática' : '');
  return [availability, height ? height + 'p' : 'Resolução desconhecida', audio, compatibilityNote(stream)].join(' · ');
}
function playbackName(title, episode) {
  const name = typeof title === 'string' ? title : title.title;
  return episode ? name + ' · T' + episode.season + ' E' + episode.number : name;
}
function playbackFailure(code) {
  const error = new Error(playbackErrorMessage(code));
  error.code = code;
  return error;
}
function playbackErrorMessage(code) {
  return ({
    metadata_timeout: 'Não foi possível encontrar os dados do torrent a tempo.',
    buffer_timeout: 'O início do vídeo não chegou a tempo.',
    storage: 'Não há espaço suficiente para preparar o vídeo.',
    invalid_media: 'O navegador não conseguiu reproduzir este formato.',
    unavailable: 'Nenhuma opção de vídeo disponível agora.',
    deadline: 'A preparação demorou demais.',
    internal: 'Não foi possível preparar o vídeo.'
  })[code] || 'Não foi possível preparar o vídeo.';
}
function makeAttemptId() {
  if (!window.crypto || !window.crypto.getRandomValues) throw playbackFailure('internal');
  const bytes = new Uint8Array(16);
  window.crypto.getRandomValues(bytes);
  return Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('');
}
function canTryNext(code) {
  return code === 'metadata_timeout' || code === 'buffer_timeout' || code === 'invalid_media';
}
function waitForPlayback(delay, signal) {
  return new Promise((resolve, reject) => {
    let timer;
    function abort() {
      clearTimeout(timer);
      signal.removeEventListener('abort', abort);
      const error = new Error('Solicitação cancelada.');
      error.name = 'AbortError';
      reject(error);
    }
    if (signal.aborted) { abort(); return; }
    timer = setTimeout(() => {
      signal.removeEventListener('abort', abort);
      resolve();
    }, delay);
    signal.addEventListener('abort', abort);
  });
}
function playbackStage(session) {
  const phase = ['starting', 'metadata', 'buffering', 'ready'].includes(session.phase) ? session.phase : 'metadata';
  const progress = (phase === 'buffering' || phase === 'ready') &&
    typeof session.progress === 'number' && Number.isFinite(session.progress) &&
    session.progress >= 0 && session.progress <= 1 ? session.progress : null;
  return { phase, progress };
}
function preparationExplanation(phase, discovery) {
  if (phase === 'options') return 'Aguardando as opções de vídeo.';
  if (phase === 'buffering') return 'Aguardando os primeiros dados verificados do vídeo.';
  if (discovery && discovery.peers === 0) return 'Nenhum peer conectado no momento. A busca continua.';
  return 'Aguardando dados do torrent. A busca continua.';
}
function showPreparation(title, episode, quality, index, total, retry) {
  dialog.classList.add('is-preparing');
  const close = dialogContent.querySelector('.dialog-close');
  dialogContent.replaceChildren(close);
  const panel = el('section', 'playback-preparation');
  const name = heading(playbackName(title, episode), 'preparation-title');
  const detail = el('p', 'preparation-detail', [
    quality ? quality + 'p' : '', total > 1 ? 'Tentativa ' + (index + 1) + ' de ' + total : ''
  ].filter(Boolean).join(' · '));
  detail.hidden = !detail.textContent;
  const ring = el('div', 'player-loading');
  ring.setAttribute('role', 'progressbar');
  ring.setAttribute('aria-label', 'Preparação do vídeo');
  ring.setAttribute('aria-valuemin', '0');
  ring.setAttribute('aria-valuemax', '100');
  const status = el('p', 'preparation-status');
  status.setAttribute('role', 'status');
  const explanation = el('p', 'preparation-explanation');
  const actions = el('div', 'preparation-actions');
  const retryButton = button('Tentar novamente', 'refresh', 'btn btn-secondary', 'retry', retry);
  const back = button('Voltar às opções', 'back', 'btn btn-secondary', 'back-options', () => playerClose && playerClose());
  const cancel = button('Cancelar', null, 'btn btn-secondary', 'cancel', () => playerClose && playerClose());
  retryButton.hidden = true;
  back.hidden = true;
  actions.append(retryButton, back, cancel);
  panel.append(name, detail, ring, status, explanation, actions);
  dialogContent.append(panel);
  name.focus({ preventScroll: true });
  function update(phase, progress, stalled, discovery) {
    status.textContent = phase === 'options' ? 'Buscando opções de vídeo'
      : phase === 'buffering' ? 'Carregando início do vídeo' : 'Buscando dados do torrent';
    const measured = typeof progress === 'number' && progress >= 0 && progress <= 1;
    ring.classList.toggle('determinate', measured);
    if (measured) {
      const percent = Math.round(progress * 100);
      ring.setAttribute('aria-valuenow', String(percent));
      ring.style.setProperty('--load-progress', percent + '%');
    } else ring.removeAttribute('aria-valuenow');
    explanation.textContent = stalled >= 5000 ? preparationExplanation(phase, discovery) : '';
    explanation.hidden = stalled < 5000;
    retryButton.hidden = stalled < 30000;
    back.hidden = stalled < 30000;
  }
  return update;
}
function showPreparationError(title, episode, code, retry) {
  dialog.classList.add('is-preparing');
  const close = dialogContent.querySelector('.dialog-close');
  dialogContent.replaceChildren(close);
  const panel = el('section', 'playback-preparation');
  const name = heading(playbackName(title, episode), 'preparation-title');
  const message = el('p', 'preparation-status', playbackErrorMessage(code));
  message.setAttribute('role', 'alert');
  const actions = el('div', 'preparation-actions');
  actions.append(
    button('Tentar novamente', 'refresh', 'btn btn-primary', 'retry', retry),
    button('Voltar às opções', 'back', 'btn btn-secondary', 'back-options', () => playerClose && playerClose())
  );
  panel.append(name, message, actions);
  dialogContent.append(panel);
  name.focus({ preventScroll: true });
}
function markPlayback(name) {
  if (typeof performance !== 'undefined' && performance.mark) performance.mark('popcorn-playback-' + name);
}
function playerError(video, message, retry = null) {
  if (activeVideo !== video || !dialog.open) return;
  if (video.clearBufferTimer) video.clearBufferTimer();
  const loading = video.parentElement.querySelector('.player-loading');
  if (loading) loading.hidden = true;
  const box = video.parentElement.querySelector('.player-message');
  if (!box) return;
  box.replaceChildren(el('p', '', message));
  if (retry) {
    const action = button('Tentar novamente', 'refresh', 'btn btn-secondary', 'retry', retry);
    box.append(action);
  }
  box.hidden = false;
}
function showPlayer(url, title, episode, direct = false, retry = null, onFormatError = null) {
  dialog.classList.remove('is-preparing');
  const close = dialogContent.querySelector('.dialog-close');
  dialogContent.replaceChildren(close);
  const video = el('video', 'video-frame');
  video.controls = true;
  video.playsInline = true;
  video.muted = false;
  video.tabIndex = 0;
  video.setAttribute('aria-label', 'Player de vídeo · ' + playbackName(title, episode));
  video.preload = 'auto';
  const loading = el('div', 'player-loading');
  loading.setAttribute('role', 'status');
  loading.setAttribute('aria-label', 'Carregando vídeo');
  let bufferTimer = null;
  const clearBufferTimer = () => { clearTimeout(bufferTimer); bufferTimer = null; };
  video.clearBufferTimer = clearBufferTimer;
  const hideLoading = () => { clearBufferTimer(); loading.hidden = true; };
  const errorBox = el('div', 'player-message');
  errorBox.setAttribute('role', 'status');
  errorBox.hidden = true;
  const audioHint = el('p', 'player-audio-hint', 'Vídeo sem som. Use os controles do vídeo para ativar o som.');
  audioHint.setAttribute('role', 'status');
  audioHint.hidden = true;
  const key = !direct && title && title.id ? episodeKey(title, episode) : null;
  let ready = false;
  let hasPlayed = false;
  let interrupted = false;
  let failed = false;
  let playGeneration = 0;
  let automaticallyMuted = false;
  let lastSave = 0;
  let lastPosition = 0;
  let resumePosition = key ? Number((progress[key] && progress[key].position) || 0) : 0;
  const save = () => {
    if (!ready || !Number.isFinite(video.currentTime)) return;
    if (video.currentTime > 0) lastPosition = video.currentTime;
    if (!key) return;
    if (video.ended || (Number.isFinite(video.duration) && video.duration > 0 && video.currentTime >= video.duration - 5)) {
      if (progress[key]) { delete progress[key]; writeStore('progress', progress); }
      return;
    }
    if (video.currentTime < 5) return;
    progress[key] = { title: normalizedTitle(title), episode: episode || null, position: video.currentTime, updated: Date.now() };
    writeStore('progress', progress);
  };
  video.savePosition = save;
  const invalidatePlay = () => { playGeneration++; };
  const attemptPlay = () => {
    if (activeVideo !== video || !dialog.open) return;
    const generation = ++playGeneration;
    errorBox.hidden = true;
    const play = mutedRetry => {
      const rejected = error => {
        if (activeVideo !== video || !dialog.open || generation !== playGeneration) return;
        if (error && error.name === 'NotAllowedError') {
          if (!video.paused) return;
          if (!mutedRetry && !video.muted) {
            automaticallyMuted = true;
            video.muted = true;
            play(true);
          } else {
            hideLoading();
            playerError(video, 'Use o controle de reprodução do vídeo para começar.');
          }
        } else if (error && error.name === 'NotSupportedError') {
          handleMediaError(4);
        } else if (error && error.name === 'AbortError') {
          hideLoading();
        } else {
          hideLoading();
          playerError(video, 'Não foi possível iniciar o vídeo.', retryMedia);
        }
      };
      try {
        const playing = video.play();
        if (playing && typeof playing.catch === 'function') playing.catch(rejected);
      } catch (error) { rejected(error); }
    };
    play(false);
  };
  const retryMedia = () => {
    if (activeVideo !== video) return;
    if (!hasPlayed && retry) { retry(); return; }
    resumePosition = lastPosition;
    failed = false;
    errorBox.hidden = true;
    loading.hidden = false;
    video.src = url;
    attemptPlay();
  };
  const showBuffering = () => {
    if (activeVideo !== video || !video.getAttribute('src') || video.paused) return;
    if (hasPlayed) interrupted = true;
    loading.hidden = false;
    if (!bufferTimer) bufferTimer = setTimeout(() => {
      if (activeVideo !== video || loading.hidden) return;
      playerError(video, 'A conexão com o vídeo foi interrompida. Tente retomar.', retryMedia);
    }, 90000);
  };
  function handleMediaError(code) {
    if (activeVideo !== video || failed || !video.getAttribute('src')) return;
    invalidatePlay();
    failed = true;
    if (!hasPlayed && (code === 3 || code === 4) && onFormatError) {
      onFormatError();
      return;
    }
    if (!hasPlayed && activeSession) { stopPlayback({ sessionId: activeSession }); activeSession = null; }
    playerError(video, code === 3 || code === 4 ? playbackErrorMessage('invalid_media')
      : 'Não foi possível carregar o vídeo.', hasPlayed ? retryMedia : retry);
  }
  video.addEventListener('loadstart', showBuffering);
  video.addEventListener('waiting', showBuffering);
  video.addEventListener('stalled', () => { if (video.readyState < 2) showBuffering(); });
  video.addEventListener('seeking', showBuffering);
  video.addEventListener('seeked', () => { if (video.readyState >= 2) hideLoading(); });
  video.addEventListener('loadeddata', hideLoading);
  video.addEventListener('canplay', hideLoading);
  video.addEventListener('loadedmetadata', () => {
    if (activeVideo !== video) return;
    ready = true;
    if (resumePosition > 5 && (!Number.isFinite(video.duration) || resumePosition < video.duration - 5)) {
      try { video.currentTime = resumePosition; } catch { /* Seeking may be unavailable. */ }
    }
  });
  video.addEventListener('playing', () => {
    if (activeVideo !== video) return;
    invalidatePlay();
    hideLoading();
    errorBox.hidden = true;
    errorBox.replaceChildren();
    if (automaticallyMuted && video.muted) audioHint.hidden = false;
    if (!hasPlayed) {
      hasPlayed = true;
      if (video.requestVideoFrameCallback) video.requestVideoFrameCallback(() => {
        if (activeVideo === video) markPlayback('first-frame');
      });
      else markPlayback('first-frame');
    } else if (interrupted) {
      markPlayback('resumed');
      interrupted = false;
    }
  });
  video.addEventListener('timeupdate', () => {
    if (activeVideo !== video) return;
    if (Number.isFinite(video.currentTime) && video.currentTime > 0) lastPosition = video.currentTime;
    if (Date.now() - lastSave > 4000) { save(); lastSave = Date.now(); }
  });
  // Interactions with native controls cancel a pending automatic attempt.
  const intervene = () => { invalidatePlay(); hideLoading(); };
  video.addEventListener('pointerdown', intervene);
  video.addEventListener('touchstart', intervene);
  video.addEventListener('keydown', intervene);
  video.addEventListener('volumechange', () => {
    if (!video.muted && video.volume > 0) {
      automaticallyMuted = false;
      audioHint.hidden = true;
    }
  });
  video.addEventListener('pause', () => {
    if (activeVideo !== video) return;
    invalidatePlay(); hideLoading(); save();
  });
  video.addEventListener('ended', () => { if (activeVideo === video) save(); });
  video.addEventListener('error', () => handleMediaError(video.error && video.error.code));
  dialogContent.append(video, loading, errorBox, audioHint);
  activeVideo = video;
  video.focus({ preventScroll: true });
  if (url) { video.src = url; attemptPlay(); }
  return video;
}
function openDirect(url, name, local = false) {
  beginModal('player');
  if (local) objectUrl = url;
  showPlayer(url, name, null, true);
}
function startPlayback(title, episode, options) {
  beginModal('player');
  if (title && title.id && history.state && history.state.popcornTitle && !history.state.popcornPlayer) {
    history.pushState({ ...history.state, popcornPlayer: true, preferredEpisode: episode || null }, '');
  }
  playerClose = () => {
    modalGeneration++;
    cleanupPlayback();
    if (history.state && history.state.popcornPlayer) history.back();
    else dialog.close();
  };
  let choices = options.choices || null;
  async function runAttempt(index) {
    const generation = ++modalGeneration;
    cleanupPlayback();
    const controller = createAbortController();
    playbackController = controller;
    const { signal } = controller;
    const stillActive = () => generation === modalGeneration && dialog.open;
    const retry = () => { if (stillActive()) runAttempt(index); };
    const source = choices && choices[index];
    const quality = source ? streamQuality(source) : options.quality || '';
    let update = showPreparation(title, episode, quality, index, choices ? choices.length : 1, retry);
    const now = () => typeof performance !== 'undefined' ? performance.now() : Date.now();
    const started = now();
    let lastChange = started;
    let phase = options.resolveSource && !choices ? (title === 'Mídia magnet' ? 'starting' : 'options') : 'starting';
    let measured = null;
    let discovery = null;
    let serverStalled = 0;
    let timedOut = false;
    const tick = () => update(phase, measured, Math.max(now() - lastChange, serverStalled), discovery);
    tick();
    const ticker = setInterval(tick, 500);
    const deadline = setTimeout(() => { timedOut = true; controller.abort(); }, 180000);
    const fail = code => {
      if (!stillActive()) return;
      if (canTryNext(code) && choices && index + 1 < choices.length) {
        runAttempt(index + 1);
        return;
      }
      modalGeneration++;
      cleanupPlayback();
      showPreparationError(title, episode, code, () => runAttempt(index));
    };
    try {
      if (!choices && options.resolveSource) {
        choices = await options.resolveSource(signal);
        if (!stillActive()) return;
        if (!choices || !choices[index]) throw playbackFailure('unavailable');
        update = showPreparation(title, episode, streamQuality(choices[index]), index, choices.length, retry);
      }
      if (!choices || !choices[index]) throw playbackFailure('unavailable');
      const current = choices[index];
      const id = makeAttemptId();
      activeAttempt = id;
      const result = await request('/api/play', {
        method: 'POST', body: JSON.stringify({ sourceId: current.id, attemptId: id }), signal
      });
      if (!stillActive()) {
        if (result.sessionId) stopPlayback({ sessionId: result.sessionId });
        return;
      }
      if (!result.sessionId || !result.url) throw playbackFailure('internal');
      activeSession = result.sessionId;
      activeAttempt = null;
      const url = new URL(result.url, location.origin);
      if (url.origin !== location.origin) throw playbackFailure('internal');
      if (phase !== 'metadata') { phase = 'metadata'; lastChange = now(); }
      while (stillActive() && !signal.aborted) {
        const session = await request(apiPath('/api/session', { sessionId: result.sessionId }), { signal });
        if (!stillActive()) return;
        if (session.state === 'error') throw playbackFailure(session.errorCode || 'internal');
        const stage = playbackStage(session);
        if (stage.phase !== phase) {
          phase = stage.phase;
          measured = null;
          lastChange = now();
        }
        if (stage.progress !== null && (measured === null || stage.progress > measured)) {
          measured = stage.progress;
          lastChange = now();
        }
        discovery = session.discovery || null;
        serverStalled = typeof session.stalledMs === 'number' && Number.isFinite(session.stalledMs) &&
          session.stalledMs >= 0 ? session.stalledMs : 0;
        tick();
        if (session.state === 'ready') {
          showPlayer(url.href, title, episode, false, retry, () => fail('invalid_media'));
          return;
        }
        await waitForPlayback(800, signal);
      }
    } catch (error) {
      if (stillActive()) fail(timedOut ? 'deadline' : error.code || 'internal');
    } finally {
      clearInterval(ticker);
      clearTimeout(deadline);
    }
  }
  runAttempt(0);
}
// Keep the catalog mounted so browser Back restores its scroll position.
window.addEventListener('popstate', event => {
  if (event.state && event.state.popcornTitle) openDetails(event.state.popcornTitle, event.state.preferredEpisode, event.state.showAlternatives, event.state.preferredQuality);
  else if (dialog.open) dialog.close();
});
dialog.addEventListener('cancel', event => {
  if (dialog.dataset.kind === 'player' && playerClose) {
    event.preventDefault();
    playerClose();
  }
});
dialog.addEventListener('close', () => {
  if (dialog.open) return;
  if ((history.state && history.state.popcornTitle)) history.back();
  if (optionsController) optionsController.abort();
  modalGeneration++;
  playerClose = null;
  cleanupPlayback();
  dialogContent.replaceChildren();
  if (currentView === 'lista') route();
});
dialog.addEventListener('click', (event) => {
  if (event.target === dialog) {
    const rect = dialog.getBoundingClientRect();
    if (event.clientX < rect.left || event.clientX > rect.right || event.clientY < rect.top || event.clientY > rect.bottom) dialog.close();
  }
});
window.addEventListener('pagehide', () => {
  modalGeneration++;
  if (optionsController) optionsController.abort();
  if (adaptiveMonitor) adaptiveMonitor.stop();
  cleanupPlayback(true);
});
window.addEventListener('pageshow', event => {
  if (event.persisted && adaptiveMonitor) adaptiveMonitor.start();
  const state = history.state;
  if ((state && state.popcornTitle) && (event.persisted || !dialog.open)) {
    openDetails(state.popcornTitle, state.preferredEpisode, state.showAlternatives, state.preferredQuality);
  }
});
const adaptiveDialog = $('#adaptive-dialog');
if (adaptiveDialog) {
  adaptiveDialog.addEventListener('close', finishAdaptiveDialog);
  adaptiveDialog.addEventListener('click', event => {
    if (event.target !== adaptiveDialog) return;
    const rect = adaptiveDialog.getBoundingClientRect();
    if (event.clientX < rect.left || event.clientX > rect.right || event.clientY < rect.top || event.clientY > rect.bottom) closeAdaptiveDialog();
  });
  adaptiveDialog.addEventListener('keydown', event => {
    if (['Escape', 'Esc', 'BrowserBack', 'Backspace'].includes(event.key)) {
      event.preventDefault();
      event.stopPropagation();
      closeAdaptiveDialog();
      return;
    }
    if (!['ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight', 'Tab'].includes(event.key)) return;
    const items = [...adaptiveDialog.querySelectorAll('button:not(:disabled), select:not(:disabled), [href]')];
    if (!items.length) return;
    const index = items.indexOf(document.activeElement);
    if (event.key === 'Tab' && !adaptiveDialog.classList.contains('adaptive-fallback')) return;
    event.preventDefault();
    const backward = event.key === 'ArrowUp' || event.key === 'ArrowLeft' || (event.key === 'Tab' && event.shiftKey);
    items[(index + (backward ? -1 : 1) + items.length) % items.length].focus();
  });
}
const changeProfile = $('#adaptive-change');
if (changeProfile) changeProfile.addEventListener('click', () => openProfileSelector(changeProfile));
if (typeof window.PopcornAdaptive === 'object') {
  adaptiveMonitor = window.PopcornAdaptive.createMonitor(window, paintAdaptive);
  adaptiveMonitor.configure(preferences.measurementEnabled !== false);
  const net = navigator.connection || navigator.mozConnection || navigator.webkitConnection;
  if (net && net.addEventListener) net.addEventListener('change', () => adaptiveMonitor.invalidate());
  let resizeTimer = null;
  window.addEventListener('resize', () => {
    clearTimeout(resizeTimer);
    resizeTimer = setTimeout(() => adaptiveMonitor.screenChanged(), 400);
  });
  window.addEventListener('orientationchange', () => adaptiveMonitor.screenChanged());
}
window.addEventListener('hashchange', () => {
  route();
  $('#content').focus();
});
try {
  updateListCount();
  route();
} catch (error) {
  // A failed initialization should always leave a readable retry screen.
  content.textContent = '';
  const message = document.createElement('p');
  message.setAttribute('role', 'alert');
  message.textContent = 'Não foi possível iniciar o catálogo. Recarregue a página para tentar novamente.';
  const retry = document.createElement('button');
  retry.type = 'button';
  retry.textContent = 'Recarregar';
  retry.addEventListener('click', () => location.reload());
  content.appendChild(message);
  content.appendChild(retry);
}
})();
