const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const app = fs.readFileSync(path.join(__dirname, '../client/app.js'), 'utf8');

// Exercise the real input, debounce and routing handlers with a deterministic clock.
function browser(hash = '#explorar') {
  let now = 0;
  let nextTimer = 1;
  const timers = new Map();
  const elements = new Map();
  const requests = [];
  const location = { hash, origin: 'http://localhost' };
  const document = { activeElement: null };
  class Element {
    constructor(tagName = '') {
      this.tagName = tagName.toUpperCase();
      this.listeners = new Map();
      this.attributes = new Map();
      this.children = [];
      this.dataset = {};
      this.style = { setProperty() {} };
      this._value = '';
      this.valueWrites = 0;
      this.selectionStart = 0;
      this.selectionEnd = 0;
    }
    get value() { return this._value; }
    set value(value) {
      this._value = value;
      this.valueWrites++;
      this.selectionStart = this.selectionEnd = value.length;
    }
    userValue(value, start = value.length, end = start) {
      this._value = value;
      this.selectionStart = start;
      this.selectionEnd = end;
    }
    addEventListener(type, fn) {
      if (!this.listeners.has(type)) this.listeners.set(type, []);
      this.listeners.get(type).push(fn);
    }
    emit(type, properties = {}) {
      const event = { preventDefault() {}, ...properties };
      for (const fn of this.listeners.get(type) || []) fn(event);
    }
    focus() { document.activeElement = this; }
    matches(selector) { return selector === ':focus' && document.activeElement === this; }
    append(...nodes) { this.children.push(...nodes); }
    replaceChildren(...nodes) { this.children = nodes; }
    setAttribute(key, value) { this.attributes.set(key, String(value)); }
    getAttribute(key) { return this.attributes.get(key) ?? null; }
    removeAttribute(key) { this.attributes.delete(key); }
  }
  function element(selector) {
    if (!elements.has(selector)) elements.set(selector, new Element());
    return elements.get(selector);
  }
  document.querySelector = element;
  document.querySelectorAll = () => [];
  document.createElement = (tag) => new Element(tag);
  document.createElementNS = (_ns, tag) => new Element(tag);
  document.createTextNode = () => new Element();
  document.addEventListener = () => {};
  const window = new Element();
  const entries = [hash];
  let position = 0;
  const history = {
    state: null,
    replaceState(state, _title, url) {
      this.state = state;
      entries[position] = location.hash = url;
    },
    pushState(state, _title, url) {
      this.state = state;
      entries.splice(++position, entries.length, url);
      location.hash = url;
    },
    back() {
      if (position > 0) { location.hash = entries[--position]; window.emit('hashchange'); }
    },
    forward() {
      if (position + 1 < entries.length) { location.hash = entries[++position]; window.emit('hashchange'); }
    }
  };
  const context = {
    document, window, location, history, URL, URLSearchParams, AbortController,
    localStorage: { getItem() { return null; }, setItem() {} },
    fetch(url, options) { requests.push({ url, options }); return new Promise(() => {}); },
    setTimeout(fn, delay) {
      const id = nextTimer++;
      timers.set(id, { at: now + delay, fn });
      return id;
    },
    clearTimeout(id) { timers.delete(id); }
  };
  vm.runInNewContext(app, context, { filename: 'app.js' });
  function advance(ms) {
    const end = now + ms;
    while (true) {
      const due = [...timers.entries()].filter(([, timer]) => timer.at <= end)
        .sort((a, b) => a[1].at - b[1].at || a[0] - b[0])[0];
      if (!due) break;
      timers.delete(due[0]);
      now = due[1].at;
      due[1].fn();
    }
    now = end;
  }
  const input = element('#search-input');
  function type(value, start, end) {
    input.userValue(value, start, end);
    input.emit('input');
  }
  function findAll(predicate, root = element('#view-content')) {
    return [ ...(predicate(root) ? [root] : []),
      ...root.children.flatMap(child => findAll(predicate, child)) ];
  }
  function filter(value) {
    return findAll(node => node.dataset.searchType === value)[0];
  }
  return { input, element, window, location, history, requests, advance, type, findAll, filter };
}

test('a trailing space survives the debounce and subsequent typing', () => {
  const b = browser();
  b.input.focus();
  b.type('Star ');
  b.advance(500);
  assert.equal(b.location.hash, '#buscar?q=Star');
  assert.equal(b.input.value, 'Star ');
  assert.equal(b.input.valueWrites, 0);
  assert.equal(b.input.selectionStart, 5);
  b.type('Star Wars');
  b.advance(500);
  assert.equal(b.location.hash, '#buscar?q=Star+Wars');
  assert.equal(b.input.value, 'Star Wars');
  assert.ok(b.requests.some(({ url }) => url.includes('search=Star+Wars')));
});

test('editing in the middle keeps the caret and does not reload for whitespace alone', () => {
  const b = browser('#buscar?q=Star+Wars');
  b.input.focus();
  const writes = b.input.valueWrites;
  const requests = b.requests.length;
  b.type('Star Wars ', 5, 5);
  b.advance(500);
  assert.equal(b.input.value, 'Star Wars ');
  assert.equal(b.input.selectionStart, 5);
  assert.equal(b.input.selectionEnd, 5);
  assert.equal(b.input.valueWrites, writes);
  assert.equal(b.requests.length, requests);
  b.type('StarX Wars', 5, 5);
  b.advance(500);
  assert.equal(b.input.selectionStart, 5);
  assert.equal(b.input.valueWrites, writes);
  assert.equal(b.requests.length, requests + 2);
  assert.ok(b.requests.slice(0, requests).every(({ options }) => options.signal.aborted));
});

test('navigation cancels pending input and restores the URL query even while focused', () => {
  const b = browser('#buscar?q=First');
  b.input.focus();
  b.type('First pending');
  // The URL changes before the browser dispatches hashchange.
  b.location.hash = '#buscar?q=Second+Title';
  b.advance(500);
  assert.equal(b.location.hash, '#buscar?q=Second+Title');
  b.window.emit('hashchange');
  assert.equal(b.input.value, 'Second Title');
  b.location.hash = '#lista';
  b.window.emit('hashchange');
  assert.equal(b.input.value, '');
  b.location.hash = '#buscar?q=First';
  b.window.emit('hashchange');
  assert.equal(b.input.value, 'First');
});

test('clearing the query returns to the previous view without erasing typed spaces', () => {
  const b = browser('#lista');
  b.input.focus();
  b.type('Star');
  b.advance(500);
  b.type('  ');
  b.advance(500);
  assert.equal(b.location.hash, '#lista');
  assert.equal(b.input.value, '  ');
  b.type('  Alien');
  b.advance(500);
  assert.equal(b.location.hash, '#buscar?q=Alien');
  assert.equal(b.input.value, '  Alien');
});

test('IME composition waits for committed text and ignores submit until then', () => {
  const b = browser();
  b.input.focus();
  b.type('A');
  b.input.emit('compositionstart');
  b.input.userValue('東');
  b.input.emit('input', { isComposing: true });
  b.element('#search-form').emit('submit');
  b.advance(1000);
  assert.equal(b.location.hash, '#explorar');
  b.input.userValue('東京');
  b.input.emit('compositionend');
  b.input.emit('input', { isComposing: false });
  b.advance(500);
  assert.equal(new URLSearchParams(b.location.hash.split('?')[1]).get('q'), '東京');
  assert.equal(b.input.value, '東京');
  assert.equal(b.input.valueWrites, 0);
});

test('type filters load only missing sections and restore from browser history', () => {
  const b = browser('#buscar?q=Star&type=movie');
  assert.equal(b.requests.length, 1);
  assert.match(b.requests[0].url, /type=movie/);
  assert.equal(b.filter('movie').getAttribute('aria-pressed'), 'true');
  assert.equal(b.filter('all').getAttribute('aria-pressed'), 'false');
  b.filter('series').focus();
  b.filter('series').emit('click');
  assert.equal(b.location.hash, '#buscar?q=Star&type=series');
  assert.equal(b.requests.length, 2);
  assert.match(b.requests[1].url, /type=series/);
  assert.equal(b.requests[0].options.signal.aborted, false);
  assert.equal(b.filter('series').getAttribute('aria-pressed'), 'true');
  b.filter('all').emit('click');
  assert.equal(b.location.hash, '#buscar?q=Star');
  assert.equal(b.requests.length, 2);
  b.history.back();
  assert.equal(b.location.hash, '#buscar?q=Star&type=series');
  assert.equal(b.filter('series').getAttribute('aria-pressed'), 'true');
  b.history.forward();
  assert.equal(b.filter('all').getAttribute('aria-pressed'), 'true');
  assert.equal(b.requests.length, 2);
});

test('editing keeps the selected type and normalizes only the search term', () => {
  const b = browser('#buscar?q=Star&type=series');
  b.input.focus();
  const writes = b.input.valueWrites;
  b.type('  Star   Wars ', 9, 9);
  b.advance(500);
  assert.equal(b.location.hash, '#buscar?q=Star+Wars&type=series');
  assert.equal(b.input.value, '  Star   Wars ');
  assert.equal(b.input.selectionStart, 9);
  assert.equal(b.input.valueWrites, writes);
  assert.equal(b.filter('series').getAttribute('aria-pressed'), 'true');
  assert.equal(b.requests.length, 2);
  assert.match(b.requests[1].url, /type=series&search=Star\+Wars/);
  b.type('  Star    Wars  ', 10, 10);
  b.advance(500);
  assert.equal(b.requests.length, 2);
  assert.equal(b.input.selectionStart, 10);
});

test('changing a filter during a pending edit uses the current query once', () => {
  const b = browser('#buscar?q=Star&type=movie');
  b.type('Star Wars ');
  b.filter('series').emit('click');
  assert.equal(b.location.hash, '#buscar?q=Star+Wars&type=series');
  assert.equal(b.input.value, 'Star Wars ');
  assert.equal(b.requests.length, 2);
  assert.match(b.requests[1].url, /type=series&search=Star\+Wars/);
  assert.equal(b.requests[0].options.signal.aborted, true);
  b.advance(500);
  assert.equal(b.requests.length, 2);
});

test('clearing and retyping retains the filter until external navigation', () => {
  const b = browser('#lista');
  b.type('Alien');
  b.advance(500);
  b.filter('movie').emit('click');
  b.type(' ');
  b.advance(500);
  assert.equal(b.location.hash, '#lista');
  assert.equal(b.input.value, ' ');
  b.type('Aliens');
  b.advance(500);
  assert.equal(b.location.hash, '#buscar?q=Aliens&type=movie');
  b.location.hash = '#filmes';
  b.window.emit('hashchange');
  b.type('Arrival');
  b.advance(500);
  assert.equal(b.location.hash, '#buscar?q=Arrival');
});

test('shared URLs canonicalize whitespace and unknown types', () => {
  const b = browser('#buscar?q=Star++Wars&type=invalid');
  assert.equal(b.location.hash, '#buscar?q=Star+Wars');
  assert.equal(b.input.value, 'Star Wars');
  assert.equal(b.filter('all').getAttribute('aria-pressed'), 'true');
  assert.equal(b.requests.length, 2);
});
