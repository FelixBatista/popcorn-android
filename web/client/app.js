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
const views = { explorar: 'Explorar', filmes: 'Filmes', series: 'Séries', lista: 'Minha lista', abrir: 'Abrir mídia', buscar: 'Busca' };
const typeName = { movie: 'Filme', series: 'Série' };
const searchTypes = [
  { value: 'all', label: 'Todos' },
  { value: 'movie', label: 'Filmes' },
  { value: 'series', label: 'Séries' }
];
const storagePrefix = 'popcorn-web-v1:';
let favorites = readStore('favorites', {});
let progress = readStore('progress', {});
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
let playbackController = null;
let objectUrl = null;
let activeVideo = null;
let playerClose = null;
let toastTimer = null;
let previousSearchView = 'explorar';
let connectionState = null;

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
  const timed = (options.method || 'GET').toUpperCase() === 'GET' && path.split('?')[0] !== '/api/session';
  const controller = timed ? createAbortController() : null;
  const externalSignal = options.signal;
  const fetchOptions = { ...options, headers: { Accept: 'application/json', ...(options.body ? { 'Content-Type': 'application/json' } : {}), ...options.headers } };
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
async function registerMagnet(locationValue) {
  beginModal('player');
  const generation = modalGeneration;
  const video = showPlayer(null, 'Mídia magnet', null, true);
  try {
    const result = await post('/api/sources', { location: locationValue });
    if (generation !== modalGeneration || !dialog.open) return;
    if (!result.sourceId) throw new Error('O servidor não retornou uma fonte.');
    await playSource(result.sourceId, { title: 'Mídia magnet' }, null);
  } catch (error) {
    if (generation === modalGeneration && dialog.open) {
      playerError(video, error.message || 'Não foi possível abrir o magnet.', () => registerMagnet(locationValue));
    }
  }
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

function stopSession(sessionId, keepalive = false) {
  if (!sessionId) return;
  const body = JSON.stringify({ sessionId });
  if (keepalive && navigator.sendBeacon) {
    const sent = navigator.sendBeacon('/api/stop', new Blob([body], { type: 'application/json' }));
    if (sent) return;
  }
  fetch('/api/stop', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body, keepalive }).catch(() => {});
}
function cleanupPlayback(keepalive = false) {
  if (playbackController) playbackController.abort();
  playbackController = null;
  if (activeVideo) {
    if (activeVideo.clearBufferTimer) activeVideo.clearBufferTimer();
    if (activeVideo.savePosition) activeVideo.savePosition();
    activeVideo.pause();
    activeVideo.removeAttribute('src');
    activeVideo.load();
    activeVideo = null;
  }
  if (activeSession) { stopSession(activeSession, keepalive); activeSession = null; }
  if (objectUrl) { URL.revokeObjectURL(objectUrl); objectUrl = null; }
}
function beginModal(kind) {
  modalGeneration++;
  if (optionsController) optionsController.abort();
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

function openDetails(rawTitle, preferredEpisode = null, showAlternatives = false) {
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
  actions.append(play, qualityControl);
  const feedback = el('div', 'watch-feedback');
  feedback.setAttribute('role', 'status');
  const alternatives = el('details', 'versions');
  const list = el('div', 'option-list');
  const toggle = el('summary', '', 'Outras versões');
  toggle.append(icon('chevron'));
  alternatives.append(toggle, list);
  alternatives.hidden = true;
  alternatives.open = showAlternatives;
  info.append(meta, name, genres, episodes, actions, feedback, synopsis, alternatives);
  dialogContent.append(art, nav, info);
  let selectedEpisode = preferredEpisode;
  let loaded = null;
  let pendingPlay = false;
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
    if (!loaded) {
      pendingPlay = true;
      play.disabled = true;
      play.querySelector('span').textContent = 'Preparando…';
      return;
    }
    const choices = stream ? [stream] : playbackChoices(loaded, quality.value);
    if (choices.length) playSource(choices[0].id, title, selectedEpisode, choices.slice(1).map(item => item.id));
  }
  async function loadOptions(episode) {
    if (optionsController) optionsController.abort();
    optionsController = createAbortController();
    const { signal } = optionsController;
    selectedEpisode = episode;
    loaded = null;
    pendingPlay = false;
    play.disabled = false;
    const resume = (progress[episodeKey(title, episode)] || {}).position > 5;
    const label = resume ? 'Continuar' : 'Assistir';
    play.querySelector('span').textContent = label;
    quality.replaceChildren(new Option('Automática', ''));
    quality.disabled = true;
    qualityControl.hidden = false;
    alternatives.hidden = true;
    list.replaceChildren();
    feedback.replaceChildren();
    try {
      const data = await request(apiPath('/api/streams', { type: title.type, id: (episode && episode.id) || title.id }), { signal });
      if (!current() || signal.aborted) return;
      loaded = (Array.isArray(data.streams) ? data.streams : []).filter(stream => stream && stream.id)
        .map(stream => ({ stream, rank: streamRank(stream) }))
        .sort((a, b) => b.rank - a.rank).map(item => item.stream);
      if (!loaded.length) throw new Error('Nenhuma opção de vídeo disponível agora.');
      play.disabled = false;
      play.querySelector('span').textContent = label;
      if (pendingPlay) { watch(); return; }
      const resolutions = [...new Set(loaded.map(streamQuality).filter(Boolean))].sort((a, b) => b - a);
      for (const resolution of resolutions) {
        const text = ({ '4320': '8K', '2160': '4K', '1440': '2K' })[resolution] || resolution + 'p';
        quality.add(new Option(text, resolution));
      }
      quality.disabled = !resolutions.length;
      qualityControl.hidden = !resolutions.length;
      alternatives.hidden = loaded.length < 2;
      if (!alternatives.hidden) {
        loaded.forEach((stream, index) => {
          const option = button('', null, 'option source-option', 'version', () => watch(stream));
          const copy = el('span', 'source-copy');
          copy.append(el('strong', '', stream.label || 'Versão ' + (index + 1)));
          const note = compatibilityNote(stream);
          if (note) copy.append(el('small', '', note));
          option.replaceChildren(copy, icon('play'));
          list.append(option);
        });
        if (showAlternatives) toggle.scrollIntoView({ block: 'nearest' });
      }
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
  if (title.type === 'movie') loadOptions(null);
  else {
    actions.hidden = true;
    episodes.textContent = 'Carregando episódios…';
  }
  function showEpisodes() {
    episodes.replaceChildren();
    episodeControls(title, selectedEpisode, episodes, episode => {
      actions.hidden = false;
      loadOptions(episode);
    });
  }
  request(apiPath('/api/details', { type: title.type, id: title.id })).then(data => {
    if (!current()) return;
    const full = normalizedTitle(data.title);
    if (!full || titleKey(full) !== titleKey(title)) throw new Error('Detalhes indisponíveis.');
    for (const key of ['title', 'year', 'description', 'poster', 'background', 'runtime']) {
      if (full[key]) title[key] = full[key];
    }
    if (full.genres.length) title.genres = full.genres;
    if (full.episodes.length) title.episodes = full.episodes;
    paintTitle();
    if (title.type === 'series') showEpisodes();
  }).catch(() => {
    if (!current() || title.type !== 'series') return;
    if (title.episodes.length) showEpisodes();
    else episodes.replaceChildren(messageBox('error', 'Episódios indisponíveis', 'Não foi possível carregar a série.',
      'Tentar novamente', () => openDetails(title, selectedEpisode)));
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
    let supported = false;
    try {
      if (!browserCanPlay.probe) browserCanPlay.probe = document.createElement('video');
      supported = !!browserCanPlay.probe.canPlayType(type);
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
  const supported = mime.some(type => canPlay(codecList ? type + '; codecs="' + codecList + '"' : type));
  if (!supported || tenBit) return container === 'mp4' ? 10 : 0;
  return ({ mp4: 100, webm: 85, mkv: 60, mov: 55 }[container] || 0)
    + (video ? 8 : 0) + (audio === 'aac' || audio === 'opus' ? 5 : 0);
}
function playbackChoices(streams, resolution = '') {
  const first = streams.find(stream => !resolution || streamQuality(stream) === resolution);
  if (!first) return [];
  const height = streamQuality(first);
  if (!height) return [first];
  const choices = [first];
  for (const stream of streams) {
    if (choices.length >= 3) break;
    if (stream.id && !choices.some(choice => choice.id === stream.id) && streamQuality(stream) === height) choices.push(stream);
  }
  return choices;
}
function compatibilityNote(stream) {
  const { container, video, audio, tenBit } = streamFormat(stream);
  if (container === 'mp4' && video === 'h264' && audio === 'aac' && !tenBit && streamRank(stream) >= 100) {
    return 'MP4 / H.264 / AAC · provável compatibilidade';
  }
  if (streamRank(stream) <= 10) return 'Formato com suporte variável no navegador';
  if (container === 'mp4') return 'MP4 · suporte depende do codec';
  return '';
}
function playbackName(title, episode) {
  const name = typeof title === 'string' ? title : title.title;
  return episode ? name + ' · T' + episode.season + ' E' + episode.number : name;
}
function playerError(video, message, retry = null) {
  if (activeVideo !== video || !dialog.open) return;
  if (video.clearBufferTimer) video.clearBufferTimer();
  const loading = video.parentElement.querySelector('.player-loading');
  if (loading) loading.hidden = true;
  const box = video.parentElement.querySelector('.player-message');
  if (!box) return;
  box.replaceChildren(el('p', '', message));
  if (retry) box.append(button('Tentar novamente', 'refresh', 'btn btn-secondary', 'retry', retry));
  box.hidden = false;
}
function showPlayer(url, title, episode, direct = false, retry = null, onFormatError = null) {
  const close = dialogContent.querySelector('.dialog-close');
  dialogContent.replaceChildren(close);
  if (title && title.id && !direct) {
    if ((history.state && history.state.popcornTitle) && !history.state.popcornPlayer) {
      history.pushState({ ...history.state, popcornPlayer: true, preferredEpisode: episode || null }, '');
    }
    playerClose = (history.state && history.state.popcornPlayer) ? () => {
      modalGeneration++;
      cleanupPlayback();
      history.back();
    } : () => openDetails(title, episode);
  }
  const video = el('video', 'video-frame');
  video.controls = true;
  video.playsInline = true;
  video.autoplay = true;
  video.tabIndex = 0;
  video.setAttribute('aria-label', 'Player de vídeo · ' + playbackName(title, episode));
  video.preload = 'auto';
  const loading = el('div', 'player-loading');
  loading.setAttribute('role', 'progressbar');
  loading.setAttribute('aria-label', 'Carregando vídeo');
  loading.setAttribute('aria-valuemin', '0');
  loading.setAttribute('aria-valuemax', '100');
  let bufferTimer = null;
  const clearBufferTimer = () => { clearTimeout(bufferTimer); bufferTimer = null; };
  video.clearBufferTimer = clearBufferTimer;
  video.setPreloadProgress = (progress) => {
    if (typeof progress !== 'number' || !Number.isFinite(progress) || progress <= 0) return;
    const percent = Math.round(Math.max(0, Math.min(1, progress)) * 100);
    loading.setAttribute('aria-valuenow', String(percent));
    loading.style.setProperty('--load-progress', percent + '%');
    loading.classList.add('determinate');
  };
  const hideLoading = () => { clearBufferTimer(); loading.hidden = true; };
  const showBuffering = () => {
    if (activeVideo !== video || !video.getAttribute('src')) return;
    loading.hidden = false;
    loading.classList.remove('determinate');
    loading.removeAttribute('aria-valuenow');
    if (retry && !bufferTimer) bufferTimer = setTimeout(() => {
      if (activeVideo !== video || loading.hidden) return;
      if (activeSession) { stopSession(activeSession); activeSession = null; }
      video.removeAttribute('src');
      video.load();
      playerError(video, 'O vídeo demorou para carregar. Tente novamente ou escolha outra versão.', retry);
    }, 90000);
  };
  video.addEventListener('loadstart', showBuffering);
  video.addEventListener('waiting', showBuffering);
  video.addEventListener('stalled', () => { if (video.readyState < 2) showBuffering(); });
  video.addEventListener('seeking', showBuffering);
  video.addEventListener('seeked', () => { if (video.readyState >= 2) hideLoading(); });
  video.addEventListener('loadeddata', hideLoading);
  video.addEventListener('canplay', hideLoading);
  video.addEventListener('playing', hideLoading);
  const errorBox = el('div', 'player-message');
  errorBox.setAttribute('role', 'alert');
  errorBox.hidden = true;
  const key = !direct && title && title.id ? episodeKey(title, episode) : null;
  let ready = false;
  let hasPlayed = false;
  let lastSave = 0;
  const save = () => {
    if (!key || !ready || !Number.isFinite(video.currentTime)) return;
    if (video.ended || (Number.isFinite(video.duration) && video.duration > 0 && video.currentTime >= video.duration - 5)) {
      if (progress[key]) { delete progress[key]; writeStore('progress', progress); }
      return;
    }
    if (video.currentTime < 5) return;
    progress[key] = { title: normalizedTitle(title), episode: episode || null, position: video.currentTime, updated: Date.now() };
    writeStore('progress', progress);
  };
  video.savePosition = save;
  video.addEventListener('loadedmetadata', () => {
    ready = true;
    const position = key ? Number((progress[key] && progress[key].position) || 0) : 0;
    if (position > 5 && (!Number.isFinite(video.duration) || position < video.duration - 5)) {
      try { video.currentTime = position; } catch { /* The stream may not support seeking. */ }
    }
    // Reveal the native controls if the browser requires a tap to play.
    const playing = video.play();
    if (playing && playing.catch) playing.catch(error => { if (error.name === 'NotAllowedError') hideLoading(); });
  });
  video.addEventListener('playing', () => { hasPlayed = true; errorBox.hidden = true; errorBox.replaceChildren(); });
  video.addEventListener('timeupdate', () => {
    if (Date.now() - lastSave > 4000) { save(); lastSave = Date.now(); }
  });
  video.addEventListener('pause', save);
  video.addEventListener('ended', save);
  video.addEventListener('error', () => {
    if (activeVideo !== video || !video.getAttribute('src')) return;
    if (activeSession) { stopSession(activeSession); activeSession = null; }
    if (!hasPlayed && ((video.error && video.error.code) === 3 || (video.error && video.error.code) === 4) && onFormatError) {
      onFormatError();
      return;
    }
    const message = (video.error && video.error.code) === 4 || (video.error && video.error.code) === 3
      ? 'O navegador não conseguiu reproduzir este vídeo.'
      : 'Não foi possível carregar o vídeo.';
    playerError(video, message, retry);
  });
  dialogContent.append(video, loading, errorBox);
  activeVideo = video;
  if (url) video.src = url;
  video.focus({ preventScroll: true });
  return video;
}
function openDirect(url, name, local = false) {
  beginModal('player');
  if (local) objectUrl = url;
  showPlayer(url, name, null, true);
}
async function playSource(sourceId, title, episode, fallbackIds = []) {
  beginModal('player');
  const generation = modalGeneration;
  const retry = () => playSource(sourceId, title, episode, fallbackIds);
  // Only automatically selected sources at the same known resolution are tried.
  const next = fallbackIds.length ? () => playSource(fallbackIds[0], title, episode, fallbackIds.slice(1)) : null;
  const video = showPlayer(null, title, episode, false, retry, next);
  const stillActive = () => generation === modalGeneration && dialog.open;
  let controller = null;
  let timeout = null;
  try {
    const result = await post('/api/play', { sourceId });
    if (!stillActive()) { if (result.sessionId) stopSession(result.sessionId); return; }
    if (!result.sessionId || !result.url) throw new Error('O servidor não retornou uma sessão válida.');
    activeSession = result.sessionId;
    const url = new URL(result.url, location.origin);
    if (url.origin !== location.origin) throw new Error('Endereço de reprodução inválido.');
    // Let the torrent engine resolve metadata and buffer its first pieces before
    // attaching the stream. The player remains mounted throughout preparation.
    controller = createAbortController();
    playbackController = controller;
    timeout = setTimeout(() => controller.abort(), 180000);
    while (stillActive()) {
      const session = await request(apiPath('/api/session', { sessionId: result.sessionId }), { signal: controller.signal });
      if (!stillActive()) return;
      if (session.state === 'ready') {
        video.src = url.href;
        return;
      }
      if (session.state === 'error') throw new Error(session.error || 'Não foi possível preparar o vídeo.');
      video.setPreloadProgress(session.progress);
      await new Promise(resolve => setTimeout(resolve, 800));
    }
  } catch (error) {
    if (!stillActive()) return;
    if (activeSession) { stopSession(activeSession); activeSession = null; }
    const message = (controller && controller.signal.aborted)
      ? 'A preparação demorou demais. Tente novamente ou escolha outra versão.'
      : error.message || 'Não foi possível carregar o vídeo.';
    playerError(video, message, retry);
  } finally {
    clearTimeout(timeout);
    if (playbackController === controller) playbackController = null;
  }
}
// Keep the catalog mounted so browser Back restores its scroll position.
window.addEventListener('popstate', event => {
  if ((event.state && event.state.popcornTitle)) openDetails(event.state.popcornTitle, event.state.preferredEpisode);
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
  cleanupPlayback(true);
});
window.addEventListener('pageshow', event => {
  const state = history.state;
  if ((state && state.popcornTitle) && (event.persisted || !dialog.open)) {
    openDetails(state.popcornTitle, state.preferredEpisode);
  }
});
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
