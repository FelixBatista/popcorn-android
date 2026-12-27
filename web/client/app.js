const $ = (selector) => document.querySelector(selector);
const content = $('#view-content');
const feature = $('#feature');
const dialog = $('#detail-dialog');
const dialogContent = $('#dialog-content');
const searchInput = $('#search-input');
const views = { explorar: 'Explorar', filmes: 'Filmes', series: 'Séries', lista: 'Minha lista', abrir: 'Abrir mídia', buscar: 'Busca' };
const typeName = { movie: 'Filme', series: 'Série' };
const storagePrefix = 'popcorn-web-v1:';
let favorites = readStore('favorites', {});
let progress = readStore('progress', {});
let currentView = 'explorar';
let currentFeature = null;
let routeController = null;
let searchTimer = null;
let modalGeneration = 0;
let optionsController = null;
let activeSession = null;
let objectUrl = null;
let activeVideo = null;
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
  let response;
  try {
    response = await fetch(path, { ...options, headers: { Accept: 'application/json', ...(options.body ? { 'Content-Type': 'application/json' } : {}), ...options.headers } });
    status(true);
  } catch (error) {
    if (error.name !== 'AbortError') status(false);
    throw error;
  }
  let body;
  try { body = await response.json(); } catch { throw new Error('O servidor retornou uma resposta inválida.'); }
  if (!response.ok) throw new Error(body.error || 'Falha na solicitação (' + response.status + ').');
  return body;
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
    image.src = src;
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
      image.src = src;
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
function addCatalogSection({ title, description, type, search = '', link, signal, onTitles }) {
  const section = el('section', 'catalog-section');
  section.append(sectionHead(title, description, link));
  const body = el('div');
  body.append(skeleton());
  section.append(body);
  content.append(section);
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
}
function renderExplore(signal) {
  feature.hidden = false;
  setFeature(null);
  let movies = null;
  let series = null;
  const chooseFeature = () => {
    const pick = movies?.[0] || (movies !== null ? series?.[0] : null);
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
function renderSearch(query, signal) {
  showHeading('Resultados da busca', 'Resultados para “' + query + '”.');
  addCatalogSection({ title: 'Filmes', type: 'movie', search: query, signal });
  addCatalogSection({ title: 'Séries', type: 'series', search: query, signal });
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
    if (!file.files?.[0]) return;
    const selected = file.files[0];
    openDirect(URL.createObjectURL(selected), selected.name, true);
    file.value = '';
  });
  fileGroup.append(fileLabel, file);
  panel.append(form, fileGroup, el('p', 'help-text', 'O arquivo local é aberto diretamente no navegador. A reprodução depende dos formatos suportados pelo seu navegador.'));
  content.append(panel);
}
async function registerMagnet(locationValue) {
  beginModal('Preparando mídia', 'loading');
  const generation = modalGeneration;
  dialogContent.append(heading('Preparando mídia'), messageBox('loading', 'Aguarde', 'Registrando o magnet no servidor local.'));
  try {
    const result = await post('/api/sources', { location: locationValue });
    if (generation !== modalGeneration || !dialog.open) return;
    if (!result.sourceId) throw new Error('O servidor não retornou uma fonte.');
    await playSource(result.sourceId, { title: 'Mídia magnet' }, null);
  } catch (error) {
    if (generation === modalGeneration && dialog.open) modalError('Não foi possível abrir o magnet', error.message);
  }
}
function route() {
  clearTimeout(searchTimer);
  if (routeController) routeController.abort();
  routeController = new AbortController();
  const raw = location.hash.slice(1) || 'explorar';
  const [name, queryString = ''] = raw.split('?');
  const view = Object.hasOwn(views, name) ? name : 'explorar';
  const query = new URLSearchParams(queryString).get('q') || '';
  currentView = view;
  announce('');
  $('#breadcrumb-current').textContent = views[view];
  document.querySelectorAll('[data-view]').forEach((a) => {
    if (a.dataset.view === view) a.setAttribute('aria-current', 'page');
    else a.removeAttribute('aria-current');
  });
  if (view === 'buscar') searchInput.value = query;
  else if (!searchInput.matches(':focus')) searchInput.value = '';
  content.replaceChildren();
  feature.hidden = view !== 'explorar';
  const signal = routeController.signal;
  if (view === 'explorar') renderExplore(signal);
  else if (view === 'filmes') renderType('movie', signal);
  else if (view === 'series') renderType('series', signal);
  else if (view === 'buscar' && query) renderSearch(query, signal);
  else if (view === 'lista') renderList();
  else if (view === 'abrir') renderOpen();
  else renderExplore(signal);
}
function runSearch() {
  const query = searchInput.value.trim();
  if (query) {
    if (currentView !== 'buscar') previousSearchView = currentView;
    const hash = '#buscar?' + new URLSearchParams({ q: query }).toString();
    if (location.hash === hash) route();
    else {
      history.replaceState(null, '', hash);
      route();
    }
  } else {
    if (currentView === 'buscar') {
      history.replaceState(null, '', '#' + (previousSearchView === 'buscar' ? 'explorar' : previousSearchView));
      route();
    }
  }
}
searchInput.addEventListener('input', () => { clearTimeout(searchTimer); searchTimer = setTimeout(runSearch, 350); });
$('#search-form').addEventListener('submit', (event) => { event.preventDefault(); clearTimeout(searchTimer); runSearch(); });
$('.skip-link').addEventListener('click', (event) => {
  event.preventDefault();
  $('#content').focus();
});
document.addEventListener('keydown', (event) => {
  if (event.key === '/' && !dialog.open && !['INPUT', 'TEXTAREA', 'SELECT'].includes(document.activeElement?.tagName) && !event.ctrlKey && !event.metaKey && !event.altKey) {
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
  if (activeVideo) {
    activeVideo.savePosition?.();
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
  optionsController?.abort();
  dialog.classList.toggle('title-page', ['details', 'preparing', 'player'].includes(kind));
  cleanupPlayback();
  dialogContent.replaceChildren();
  dialog.dataset.kind = kind;
  const close = button('Fechar', null, 'dialog-close', 'close', () => dialog.close());
  close.replaceChildren(icon('close'));
  close.setAttribute('aria-label', 'Fechar');
  dialogContent.append(close);
  if (!dialog.open) dialog.showModal();
  dialog.scrollTop = 0;
  const generation = modalGeneration;
  queueMicrotask(() => {
    if (generation === modalGeneration && dialog.open) dialogContent.querySelector('#dialog-title')?.focus({ preventScroll: true });
  });
}
function heading(text, className = 'dialog-heading') {
  const h = el('h2', className, text);
  h.id = 'dialog-title';
  h.tabIndex = -1;
  return h;
}
function modalError(title, message, backFn = null) {
  const close = dialogContent.querySelector('.dialog-close');
  dialogContent.replaceChildren(close, heading(title), messageBox('error', 'Falha na reprodução', message || 'Tente novamente.'));
  if (backFn) dialogContent.append(button('Voltar', 'back', 'btn btn-secondary', 'back', backFn));
  dialogContent.querySelector('#dialog-title')?.focus();
}
function streamQuality(stream) {
  const match = String(stream.label || '').match(/(?:^|[^a-z0-9])(4320p?|2160p?|1440p?|1080p?|720p?|480p?|360p?|8k|4k|2k)(?![a-z0-9])/i);
  if (!match) return '';
  const key = match[1].toLowerCase().replace(/p$/, '');
  return ({ '8k': '4320', '4k': '2160', '2k': '1440' })[key] || key;
}

function episodeControls(title, preferred, container, selectEpisode) {
  const episodes = title.episodes.filter(ep => ep?.id)
    .sort((a, b) => a.season - b.season || a.number - b.number);
  if (!episodes.length) {
    container.append(el('p', 'help-text', 'Nenhum episódio disponível.'));
    return;
  }
  const first = episodes.find(ep => ep.id === preferred?.id) ||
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
  if (!dialog.open && !history.state?.popcornTitle) {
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
      image.src = src;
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
    const choice = stream || loaded.find(item => !quality.value || streamQuality(item) === quality.value);
    if (choice) playSource(choice.id, title, selectedEpisode);
  }
  async function loadOptions(episode) {
    optionsController?.abort();
    optionsController = new AbortController();
    const { signal } = optionsController;
    selectedEpisode = episode;
    loaded = null;
    pendingPlay = false;
    play.disabled = false;
    const resume = progress[episodeKey(title, episode)]?.position > 5;
    const label = resume ? 'Continuar' : 'Assistir';
    play.querySelector('span').textContent = label;
    quality.replaceChildren(new Option('Automática', ''));
    quality.disabled = true;
    qualityControl.hidden = false;
    alternatives.hidden = true;
    list.replaceChildren();
    feedback.replaceChildren();
    try {
      const data = await request(apiPath('/api/streams', { type: title.type, id: episode?.id || title.id }), { signal });
      if (!current() || signal.aborted) return;
      loaded = (Array.isArray(data.streams) ? data.streams : []).filter(stream => stream?.id)
        .sort((a, b) => streamRank(b) - streamRank(a));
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
        loaded?.length === 0 ? error.message : 'Não foi possível carregar as opções de vídeo.',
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
function streamRank(stream) {
  const label = String(stream.label || '');
  const mp4 = /\b(mp4|m4v)\b/i.test(label);
  const h264 = /\b(h[ .-]?264|x[ .-]?264|avc)\b/i.test(label);
  const hevc = /\b(h[ .-]?265|x[ .-]?265|hevc|av1)\b/i.test(label);
  const mkv = /\b(mkv|matroska)\b/i.test(label);
  if (mp4 && h264) return 4;
  if (mp4 && !hevc) return 3;
  if (h264) return 2;
  if (hevc || mkv) return 0;
  return 1;
}
function compatibilityNote(stream) {
  const rank = streamRank(stream);
  if (rank === 4) return 'MP4 / H.264 · provável compatibilidade';
  if (rank === 3) return 'MP4 · suporte depende do codec';
  if (rank === 0) return 'Formato com suporte variável no navegador';
  return '';
}
function playbackName(title, episode) {
  const name = typeof title === 'string' ? title : title.title;
  return episode ? name + ' · T' + episode.season + ' E' + episode.number : name;
}
function showPlayer(url, title, episode, direct = false) {
  const close = dialogContent.querySelector('.dialog-close');
  dialogContent.replaceChildren(close, heading(playbackName(title, episode)));
  const video = el('video', 'video-frame');
  video.controls = true;
  video.playsInline = true;
  video.tabIndex = 0;
  video.setAttribute('aria-label', 'Player de vídeo · ' + playbackName(title, episode));
  video.preload = 'metadata';
  const errorBox = el('div', 'player-message');
  const key = !direct && title?.id ? episodeKey(title, episode) : null;
  let ready = false;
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
    const position = key ? Number(progress[key]?.position || 0) : 0;
    if (position > 5 && (!Number.isFinite(video.duration) || position < video.duration - 5)) {
      try { video.currentTime = position; } catch { /* The stream may not support seeking. */ }
    }
    video.play().catch(error => {
      if (error.name === 'NotAllowedError' && activeVideo === video) {
        errorBox.textContent = 'Toque em reproduzir no vídeo para começar.';
      }
    });
  });
  video.addEventListener('playing', () => errorBox.replaceChildren());
  video.addEventListener('timeupdate', () => {
    if (Date.now() - lastSave > 4000) { save(); lastSave = Date.now(); }
  });
  video.addEventListener('pause', save);
  video.addEventListener('ended', save);
  video.addEventListener('error', () => {
    const message = video.error?.code === 4 || video.error?.code === 3
      ? 'O navegador não conseguiu decodificar este vídeo. Tente outra versão nos detalhes.'
      : 'Não foi possível carregar o vídeo. Verifique a conexão ou escolha outra versão.';
    errorBox.replaceChildren(messageBox('error', 'Vídeo indisponível', message));
  });
  dialogContent.append(video, errorBox);
  if (!direct && title?.id) {
    const actions = el('div', 'action-row');
    actions.append(button('Voltar aos detalhes', 'back', 'btn btn-secondary', 'back', () => openDetails(title, episode, !!video.error)));
    dialogContent.append(actions);
  }
  activeVideo = video;
  video.src = url;
  dialogContent.querySelector('#dialog-title')?.focus({ preventScroll: true });
}
function openDirect(url, name, local = false) {
  beginModal('player');
  if (local) objectUrl = url;
  showPlayer(url, name, null, true);
}
async function playSource(sourceId, title, episode) {
  beginModal('preparing');
  const generation = modalGeneration;
  dialogContent.append(heading('Preparando reprodução'));
  dialogContent.append(messageBox('loading', 'Aguarde', 'Estamos preparando o vídeo. Isso pode levar alguns instantes.'));
  dialogContent.append(button('Cancelar', 'close', 'btn btn-secondary', 'cancel', title?.id
    ? () => openDetails(title, episode)
    : () => { dialog.close(); location.hash = 'abrir'; }));
  const stillActive = () => generation === modalGeneration && dialog.open;
  try {
    const result = await post('/api/play', { sourceId });
    if (!stillActive()) { if (result.sessionId) stopSession(result.sessionId); return; }
    if (!result.sessionId || !result.url) throw new Error('O servidor não retornou uma sessão válida.');
    activeSession = result.sessionId;
    const url = new URL(result.url, location.origin);
    if (url.origin !== location.origin) throw new Error('Endereço de reprodução inválido.');
    const deadline = Date.now() + 120000;
    while (stillActive()) {
      if (Date.now() > deadline) throw new Error('A preparação excedeu o tempo limite.');
      const session = await request(apiPath('/api/session', { sessionId: result.sessionId }));
      if (!stillActive()) return;
      if (session.state === 'ready') {
        dialog.dataset.kind = 'player';
        showPlayer(url.href, title, episode);
        return;
      }
      if (session.state === 'error') throw new Error(session.error || 'Não foi possível preparar o vídeo.');
      await new Promise((resolve) => setTimeout(resolve, 800));
    }
  } catch (error) {
    if (!stillActive()) return;
    if (activeSession) { stopSession(activeSession); activeSession = null; }
    modalError('Reprodução indisponível', error.message, title?.id
      ? () => openDetails(title, episode, true)
      : () => { dialog.close(); location.hash = 'abrir'; });
  }
}
// Keep the catalog mounted so browser Back restores its scroll position.
window.addEventListener('popstate', event => {
  if (event.state?.popcornTitle) openDetails(event.state.popcornTitle, event.state.preferredEpisode);
  else if (dialog.open) dialog.close();
});
dialog.addEventListener('close', () => {
  if (dialog.open) return;
  if (history.state?.popcornTitle) history.back();
  optionsController?.abort();
  modalGeneration++;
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
  optionsController?.abort();
  cleanupPlayback(true);
});
window.addEventListener('pageshow', event => {
  const state = history.state;
  if (state?.popcornTitle && (event.persisted || !dialog.open)) {
    openDetails(state.popcornTitle, state.preferredEpisode);
  }
});
window.addEventListener('hashchange', () => {
  route();
  $('#content').focus();
});
updateListCount();
route();
