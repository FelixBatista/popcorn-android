const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const app = fs.readFileSync(path.join(__dirname, '../client/app.js'), 'utf8');
const helpers = app.slice(app.indexOf('function heightLabel('), app.indexOf('function adaptiveProfile('));
const selector = app.slice(app.indexOf('function openProfileSelector('), app.indexOf('function paintAdaptive('));

function fixture() {
  const options = [];
  const settings = { textContent: '' };
  function element(tag, className = '', textContent = '') {
    return {
      tag, className, textContent, dataset: {}, children: [], hidden: false,
      append(...children) { this.children.push(...children); },
      setAttribute() {},
      querySelector(query) {
        return this.children.find(child => query === 'span' ? child.tag === 'span' : child.className === 'adaptive-warning');
      }
    };
  }
  const context = {
    document: { querySelectorAll: () => options },
    $: query => query === '#settings-default-height' ? settings : null,
    el: element,
    button(label) { const result = element('button'); result.append(element('span', '', label)); return result; },
    openAdaptiveDialog(_title, build) {
      const body = element('div');
      build(body);
      options.push(...body.children[1].children);
    },
    closeAdaptiveDialog() {}, notify() {}
  };
  const api = vm.runInNewContext(`
    const adaptiveHeights = [360, 480, 720, 1080, 1440, 2160, 4320];
    let adaptiveHomeDecision = null, adaptiveHomeFailed = false, preferences = {};
    ` + helpers + selector + `
    ({ automaticProfileLabel, paintProfileLabels, openProfileSelector,
       decide(value) { adaptiveHomeDecision = value; },
       fail(value) { adaptiveHomeFailed = value; },
       prefer(value) { preferences.defaultHeight = value; } })
  `, context);
  return { api, options, settings };
}

test('the default selector and settings follow the latest estimated ceiling', () => {
  const { api, options, settings } = fixture();
  api.openProfileSelector();
  assert.equal(options[0].querySelector('span').textContent, 'Automático · avaliando');
  api.decide({ ceiling: 720 });
  api.paintProfileLabels();
  assert.equal(options[0].querySelector('span').textContent, 'Automático · 720p');
  assert.equal(settings.textContent, 'Automático · 720p');
  assert.equal(options[4].querySelector('.adaptive-warning').hidden, false);
  api.decide({ ceiling: 1440 });
  api.paintProfileLabels();
  assert.equal(options[0].querySelector('span').textContent, 'Automático · 2K');
  assert.equal(options[4].querySelector('.adaptive-warning').hidden, true);
  api.prefer(1080);
  api.paintProfileLabels();
  assert.equal(settings.textContent, 'Padrão fixo · 1080p');
});
test('unavailable and incompatible estimates are identified', () => {
  const { api } = fixture();
  api.fail(true);
  assert.match(api.automaticProfileLabel(), /estimativa indisponível/);
  api.decide({ ceiling: 0 });
  assert.match(api.automaticProfileLabel(), /sem resolução compatível/);
});
