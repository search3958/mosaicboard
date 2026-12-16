import test from 'node:test';
import assert from 'node:assert/strict';

import { ErrorCodes } from '../core/errors.js';
import { validateManifest } from '../core/runtime.js';
import {
  I18nCatalog,
  detectLocale,
  hasStringRefs,
  isLocaleTag,
  normalizeLocale,
  resolveStringRefs,
  validateLocaleResource,
} from '../core/i18n.js';
import { createExampleRuntime, createMemoryRuntime, FakeRenderer, findAllNodes } from './helpers.mjs';

const baseManifest = (extra = {}) => JSON.parse(JSON.stringify({
  name: 'I18n',
  entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
  ...extra,
}));

// --- manifest -------------------------------------------------------------------------

test('manifest accepts defaultLocale and locale file map, rejects malformed values', () => {
  const ok = validateManifest(baseManifest({
    defaultLocale: 'en',
    locales: { en: 'locales/en.json', ja: 'locales/ja.json', 'pt-BR': 'locales/pt-BR.json' },
  }));
  assert.equal(ok.defaultLocale, 'en');
  assert.deepEqual(Object.keys(ok.locales), ['en', 'ja', 'pt-BR']);

  const bad = [
    [{ defaultLocale: 'english!' }, /defaultLocale/],
    [{ locales: [] }, /locales/],
    [{ locales: {} }, /at least one locale/],
    [{ locales: { en: '' } }, /locales\.en/],
    [{ locales: { 'not a tag': 'x.json' } }, /invalid locale tag/],
    [{ defaultLocale: 'ja', locales: { en: 'en.json' } }, /defaultLocale/],
  ];
  for (const [extra, pattern] of bad) {
    assert.throws(() => validateManifest(baseManifest(extra)), (err) => {
      assert.equal(err.code, ErrorCodes.MANIFEST_INVALID, JSON.stringify(extra));
      assert.match(err.message, pattern);
      return true;
    }, JSON.stringify(extra));
  }
});

test('locale helpers normalise tags and expand @string references', () => {
  assert.equal(isLocaleTag('ja'), true);
  assert.equal(isLocaleTag('ja-JP'), true);
  assert.equal(isLocaleTag('en_US'), false);
  assert.equal(normalizeLocale(' JA_jp '), 'ja-jp');
  assert.equal(hasStringRefs('@string/hello'), true);
  assert.equal(hasStringRefs('Hello @string/name!'), true);
  assert.equal(hasStringRefs('plain text'), false);
  assert.equal(resolveStringRefs('Hi @string/name and @string/missing', (key) => (key === 'name' ? '太郎' : undefined)), 'Hi 太郎 and @string/missing');
});

test('detectLocale picks exact, base language, fallback, then the first locale', () => {
  const available = ['en', 'ja', 'pt-BR'];
  assert.equal(detectLocale(available, ['ja-JP']), 'ja');
  assert.equal(detectLocale(available, ['pt-br']), 'pt-BR');
  assert.equal(detectLocale(available, ['fr-FR', 'ja']), 'ja');
  assert.equal(detectLocale(available, ['fr'], 'en'), 'en');
  assert.equal(detectLocale(available, [], 'de'), 'en');
  assert.equal(detectLocale([], ['ja'], 'ja'), 'ja');
  assert.equal(detectLocale(['en', 'ja'], ['ja-JP'], 'en'), 'ja');
});

test('I18nCatalog falls back to the default locale and rejects unknown locales', () => {
  const catalog = new I18nCatalog({
    defaultLocale: 'en',
    resources: {
      en: { hello: 'Hello', only_en: 'Default only', nested: 'Hi @string/hello' },
      ja: { hello: 'こんにちは' },
    },
    preferred: ['ja-JP'],
  });
  assert.equal(catalog.locale, 'ja');
  assert.equal(catalog.t('hello'), 'こんにちは');
  assert.equal(catalog.t('only_en'), 'Default only', 'missing keys fall back to the default locale');
  assert.equal(catalog.t('missing'), 'missing', 'unknown keys come back as the key');
  assert.equal(catalog.has('hello'), true);
  assert.equal(catalog.has('only_en'), true);
  assert.equal(catalog.has('nope'), false);
  assert.equal(catalog.translate('Say @string/hello'), 'Say こんにちは');
  assert.equal(catalog.setLocale('EN'), 'en');
  assert.equal(catalog.t('hello'), 'Hello');
  assert.throws(() => catalog.setLocale('fr'), /unknown locale 'fr'.*en, ja/);
  const empty = new I18nCatalog();
  assert.equal(empty.locale, 'en');
  assert.equal(empty.t('any'), 'any');
});

test('validateLocaleResource requires a flat object of strings', () => {
  assert.deepEqual(validateLocaleResource({ a: 'x', b: 'y' }, { file: 'ja.json' }), { a: 'x', b: 'y' });
  for (const data of [[], null, 'x', { a: 1 }, { '': 'x' }]) {
    assert.throws(() => validateLocaleResource(data, { file: 'ja.json', locale: 'ja' }), /locale resource|must be a string|must not be empty|value for/);
  }
});

// --- runtime ----------------------------------------------------------------------------

const I18N_MANIFEST = JSON.stringify({
  name: 'I18n app',
  entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
  defaultLocale: 'en',
  locales: { en: 'locales/en.json', ja: 'locales/ja.json' },
});

const I18N_UI = `<window title="@string/title">
  <column>
    <text id="hello">@string/hello</text>
    <text id="inline">Hi @string/name!</text>
    <text id="fallback">@string/only_en</text>
    <input id="field" placeholder="@string/placeholder"/>
    <button id="switchJa" on-click="switchJa">@string/switchJa</button>
    <button id="switchEn" on-click="switchEn">@string/switchEn</button>
    <button id="bad" on-click="bad">Bad</button>
    <text id="info" bind="info">-</text>
    <select id="picker" bind="picker" on-change="picked">
      <option value="en">@string/langEn</option>
      <option value="ja">@string/langJa</option>
    </select>
    <list><list-item id="row" value="r">@string/hello</list-item></list>
    <tabs id="tabs"><tab value="a">@string/hello</tab><tab value="b">@string/only_en</tab></tabs>
    <bottom-nav id="nav"><bottom-nav-item id="navA" value="a" icon="home" label="@string/hello"/></bottom-nav>
  </column>
</window>`;

const I18N_WREN = `class App {
  construct new() {
    var hasHello = I18n.has("hello") ? "yes" : "no"
    var hasNope = I18n.has("nope") ? "yes" : "no"
    UI.set("info", I18n.locale + ":" + I18n.t("hello") + ":" + I18n.t("only_en") + ":" + hasHello + ":" + hasNope)
  }
  switchJa() {
    I18n.setLocale("ja")
    UI.set("info", I18n.locale + ":" + I18n.t("hello"))
  }
  switchEn() {
    I18n.setLocale("en")
    UI.set("info", I18n.locale + ":" + I18n.t("hello"))
  }
  bad() {
    I18n.setLocale("fr")
  }
  picked() {
    I18n.setLocale(UI.get("picker"))
    UI.set("info", I18n.locale)
  }
}`;

const i18nFiles = (overrides = {}) => ({
  '/mem/manifest.json': I18N_MANIFEST,
  '/mem/app/main.ui': I18N_UI,
  '/mem/app/main.wren': I18N_WREN,
  '/mem/locales/en.json': JSON.stringify({
    title: 'I18n app', hello: 'Hello', name: 'Taro', only_en: 'Default only',
    placeholder: 'Type here', switchJa: 'Japanese', switchEn: 'English',
    langEn: 'English', langJa: '日本語',
  }),
  '/mem/locales/ja.json': JSON.stringify({
    title: '多言語アプリ', hello: 'こんにちは', name: '太郎',
    placeholder: 'ここに入力', switchJa: '日本語', switchEn: '英語',
    langEn: 'English', langJa: '日本語',
  }),
  ...overrides,
});

class LocaleRecordingRenderer extends FakeRenderer {
  constructor() {
    super();
    this.localeUpdates = [];
  }
  updateLocale(node) {
    this.localeUpdates.push({ tag: node.tag, id: node.id ?? null });
  }
}

test('runtime localises UI text, attributes and Wren content from browser languages', async () => {
  const renderer = new LocaleRecordingRenderer();
  const { runtime } = createMemoryRuntime(i18nFiles(), { renderer, preferredLanguages: ['ja-JP', 'en'] });
  await runtime.start('/mem/manifest.json');

  assert.equal(runtime.i18n.locale, 'ja');
  assert.equal(runtime.tree.attrs.title, '多言語アプリ');
  assert.equal(runtime.idIndex.get('hello').value, 'こんにちは');
  assert.equal(runtime.idIndex.get('inline').value, 'Hi 太郎!');
  assert.equal(runtime.idIndex.get('fallback').value, 'Default only', 'missing ja key falls back to en');
  assert.equal(runtime.idIndex.get('field').attrs.placeholder, 'ここに入力');
  assert.equal(runtime.idIndex.get('switchJa').value, '日本語');
  assert.equal(runtime.state.get('info'), 'ja:こんにちは:Default only:yes:no');
  assert.equal(runtime.idIndex.get('picker').attrs && runtime.idIndex.get('picker').value, 'en');
  // The options/tabs/nav labels were localised before mounting.
  const options = findAllNodes(runtime.tree, (n) => n.tag === 'option');
  assert.deepEqual(options.map((n) => n.children[0].value), ['English', '日本語']);

  // I18n.setLocale from Wren re-localises the tree in place and refreshes the renderer.
  renderer.localeUpdates.length = 0;
  assert.equal(await runtime.dispatch(runtime.idIndex.get('switchEn'), 'click'), true);
  assert.equal(runtime.i18n.locale, 'en');
  assert.equal(runtime.state.get('info'), 'en:Hello');
  assert.equal(runtime.tree.attrs.title, 'I18n app');
  assert.equal(runtime.idIndex.get('hello').value, 'Hello');
  assert.equal(runtime.idIndex.get('inline').value, 'Hi Taro!');
  assert.equal(runtime.idIndex.get('switchJa').value, 'Japanese');
  assert.equal(runtime.idIndex.get('field').attrs.placeholder, 'Type here');
  assert.ok(renderer.localeUpdates.some((u) => u.tag === 'window'), 'window title refreshed');
  assert.ok(renderer.localeUpdates.some((u) => u.tag === 'select' && u.id === 'picker'), 'select refreshed');
  assert.ok(renderer.localeUpdates.some((u) => u.tag === 'text' && u.id === 'hello'), 'text refreshed');

  // The switch back restores Japanese; raw @string references were preserved.
  assert.equal(await runtime.dispatch(runtime.idIndex.get('switchJa'), 'click'), true);
  assert.equal(runtime.i18n.locale, 'ja');
  assert.equal(runtime.idIndex.get('hello').value, 'こんにちは');
});

test('I18n.setLocale with an unavailable locale reports UI_API_ERROR', async () => {
  const { runtime } = createMemoryRuntime(i18nFiles(), { preferredLanguages: ['en'] });
  await runtime.start('/mem/manifest.json');
  assert.equal(runtime.i18n.locale, 'en');
  const before = runtime.idIndex.get('hello').value;
  const ok = await runtime.dispatch(runtime.idIndex.get('bad'), 'click');
  assert.equal(ok, false);
  assert.ok(runtime.errors.length >= 1);
  const error = runtime.errors[runtime.errors.length - 1];
  assert.equal(error.code, ErrorCodes.UI_API_ERROR);
  assert.match(error.message, /I18n\.setLocale: unknown locale 'fr' \(available: en, ja\)/);
  assert.equal(runtime.i18n.locale, 'en', 'locale is unchanged after a rejected switch');
  assert.equal(runtime.idIndex.get('hello').value, before);
});

test('select change drives I18n.setLocale through Wren', async () => {
  const { runtime } = createMemoryRuntime(i18nFiles(), { preferredLanguages: ['en-US'] });
  await runtime.start('/mem/manifest.json');
  assert.equal(runtime.i18n.locale, 'en');
  await runtime.handleChange(runtime.idIndex.get('picker'), 'ja');
  assert.equal(runtime.i18n.locale, 'ja');
  assert.equal(runtime.state.get('info'), 'ja');
  assert.equal(runtime.idIndex.get('hello').value, 'こんにちは');
});

test('missing or invalid locale files fail startup with clear error codes', async () => {
  const missing = createMemoryRuntime({
    ...i18nFiles(),
    '/mem/manifest.json': JSON.stringify({
      name: 'Broken', entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
      defaultLocale: 'en', locales: { en: 'locales/en.json', ja: 'locales/nope.json' },
    }),
  });
  await assert.rejects(missing.runtime.start('/mem/manifest.json'), (err) => {
    assert.equal(err.code, ErrorCodes.LOCALE_NOT_FOUND);
    assert.match(err.message, /Locale file not found: locales\/nope\.json/);
    return true;
  });

  const invalidJson = createMemoryRuntime(i18nFiles({ '/mem/locales/ja.json': '{ not json' }));
  await assert.rejects(invalidJson.runtime.start('/mem/manifest.json'), (err) => {
    assert.equal(err.code, ErrorCodes.LOCALE_INVALID);
    assert.match(err.message, /not valid JSON/);
    return true;
  });

  const invalidShape = createMemoryRuntime(i18nFiles({ '/mem/locales/ja.json': JSON.stringify({ hello: 42 }) }));
  await assert.rejects(invalidShape.runtime.start('/mem/manifest.json'), (err) => {
    assert.equal(err.code, ErrorCodes.LOCALE_INVALID);
    assert.match(err.message, /value for 'hello' must be a string/);
    return true;
  });
});

test('kit example ships English and Japanese resources and switches live', async () => {
  const en = createExampleRuntime('kit', { preferredLanguages: ['en-US'] });
  await en.runtime.start(en.manifestUrl);
  assert.equal(en.runtime.i18n.locale, 'en');
  assert.equal(en.runtime.tree.attrs.title, 'Kit');
  assert.equal(en.runtime.idIndex.get('note').attrs.placeholder, 'Write something to keep');
  assert.equal(en.runtime.state.get('langMessage'), 'I18n.t works in Wren too.');
  assert.equal(en.runtime.state.get('language'), 'en');

  const ja = createExampleRuntime('kit', { preferredLanguages: ['ja-JP'] });
  await ja.runtime.start(ja.manifestUrl);
  assert.equal(ja.runtime.i18n.locale, 'ja');
  assert.equal(ja.runtime.tree.attrs.title, 'キット');
  assert.equal(ja.runtime.idIndex.get('note').attrs.placeholder, '残しておきたいことを書く');
  assert.equal(ja.runtime.state.get('langMessage'), 'Wren の I18n.t も動いています。');
  assert.equal(ja.runtime.state.get('language'), 'ja');
  assert.equal(ja.runtime.state.get('status'), '準備完了');
  assert.equal(ja.runtime.state.get('reply'), 'ほかに何かある？');

  // Switch to English through the select's change handler (Wren I18n.setLocale).
  await ja.runtime.handleChange(ja.runtime.idIndex.get('language'), 'en');
  assert.equal(ja.runtime.i18n.locale, 'en');
  assert.equal(ja.runtime.tree.attrs.title, 'Kit');
  assert.equal(ja.runtime.state.get('langMessage'), 'I18n.t works in Wren too.');
  assert.equal(ja.runtime.idIndex.get('note').attrs.placeholder, 'Write something to keep');
  assert.equal(ja.runtime.idIndex.get('openSmooth').value, 'Smooth');
});
