import test from 'node:test';
import assert from 'node:assert/strict';

import { ErrorCodes } from '../core/errors.js';
import { createExampleRuntime, createMemoryRuntime, errorFields, findAllNodes } from './helpers.mjs';

test('navigation example: embedded window shares state, events and cleans up on navigation', async () => {
  const ctx = createExampleRuntime('navigation');
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);

  assert.equal(runtime.tree.attrs.title, 'Navigation');
  const firstWidgetBtn = runtime.idIndex.get('widgetInc');
  assert.ok(firstWidgetBtn, 'embedded widget elements are indexed');
  assert.equal(runtime.events.has(firstWidgetBtn, 'click'), true);
  assert.equal(runtime.events.size, 4, '3 main buttons + 1 embedded button');

  // Embedded button drives shared App state, mirrored outside the embed.
  assert.equal(await runtime.dispatch(firstWidgetBtn, 'click'), true);
  assert.equal(await runtime.dispatch(firstWidgetBtn, 'click'), true);
  assert.equal(runtime.state.get('widgetCount'), '2');
  assert.equal(runtime.idIndex.get('mainWidgetCount').value, '2');
  assert.equal(runtime.idIndex.get('widgetCount').value, '2');

  // Typing in the embedded input updates the outer mirror and main input.
  runtime.handleInput(runtime.idIndex.get('widgetNote'), 'shared from embed');
  assert.equal(runtime.state.get('note'), 'shared from embed');
  assert.equal(runtime.idIndex.get('mainNote').value, 'shared from embed');
  const noteTexts = findAllNodes(runtime.tree, (n) => n.tag === 'text' && n.bind === 'note');
  assert.ok(noteTexts.length >= 1);
  assert.ok(noteTexts.every((n) => n.value === 'shared from embed'));

  // main -> details
  assert.equal(await runtime.dispatch(runtime.idIndex.get('openDetails'), 'click'), true);
  assert.equal(runtime.currentScreen, 'details');
  assert.equal(runtime.tree.attrs.title, 'Details');
  assert.deepEqual(runtime.history, ['main']);
  assert.equal(renderer.destroyCount, 1);
  assert.equal(runtime.events.size, 3);
  // Old embedded elements and their event bindings are gone.
  assert.equal(runtime.events.has(firstWidgetBtn, 'click'), false);
  assert.equal(runtime.idIndex.has('widgetInc'), false);
  assert.ok(findAllNodes(runtime.tree, (n) => n.bind === 'note').every((n) => n.value === 'shared from embed'));
  assert.equal(runtime.idIndex.get('detailsWidgetCount').value, '2');

  // details -> settings
  assert.equal(await runtime.dispatch(runtime.idIndex.get('detailsToSettings'), 'click'), true);
  assert.equal(runtime.currentScreen, 'settings');
  assert.deepEqual(runtime.history, ['main', 'details']);
  assert.equal(runtime.events.size, 2);

  // settings -> back -> details
  assert.equal(await runtime.dispatch(runtime.idIndex.get('backFromSettings'), 'click'), true);
  assert.equal(runtime.currentScreen, 'details');
  assert.deepEqual(runtime.history, ['main']);
  assert.equal(renderer.destroyCount, 3);

  // details -> back -> main (history empty, embed rebuilt with current state)
  assert.equal(await runtime.dispatch(runtime.idIndex.get('backFromDetails'), 'click'), true);
  assert.equal(runtime.currentScreen, 'main');
  assert.deepEqual(runtime.history, []);
  const rebuiltWidgetBtn = runtime.idIndex.get('widgetInc');
  assert.ok(rebuiltWidgetBtn);
  assert.notEqual(rebuiltWidgetBtn, firstWidgetBtn);
  assert.equal(runtime.events.has(rebuiltWidgetBtn, 'click'), true);
  assert.equal(runtime.idIndex.get('widgetCount').value, '2');
  assert.equal(runtime.idIndex.get('widgetNote').value, 'shared from embed');

  // UI.canBack() reflects the empty history.
  assert.equal(await runtime.dispatch(runtime.idIndex.get('refreshHistory'), 'click'), true);
  assert.equal(runtime.state.get('historyText'), 'Can go back: false');
  assert.equal(runtime.errors.length, 0);
});

test('UI.back() and UI.canBack() work through Wren; empty history is an error', async () => {
  const ui = `<window title="Hist">
  <column>
    <button id="toA" on-click="toA">A</button>
    <button id="back" on-click="goBack">Back</button>
    <button id="check" on-click="check">Check</button>
    <text id="hist" bind="hist">-</text>
  </column>
</window>`;
  const screenA = `<window title="A">
  <column>
    <text>A screen</text>
    <button id="toMain" on-click="goHome">Home</button>
    <button id="backA" on-click="goBack">Back</button>
  </column>
</window>`;
  const wren = [
    'class App {',
    '  construct new() { UI.set("hist", "none") }',
    '  toA() { UI.navigate("a") }',
    '  goHome() { UI.navigate("main") }',
    '  goBack() { UI.back() }',
    '  check() { UI.set("hist", "canBack=" + UI.canBack().toString) }',
    '}',
  ].join('\n');
  const ctx = createMemoryRuntime({
    '/mem/manifest.json': JSON.stringify({
      name: 'Hist',
      entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
      screens: { a: 'app/a.ui' },
    }),
    '/mem/app/main.ui': ui,
    '/mem/app/a.ui': screenA,
    '/mem/app/main.wren': wren,
  });
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);

  // Empty history: UI.canBack() is false and UI.back() reports UI_HISTORY_EMPTY.
  assert.equal(await runtime.dispatch(runtime.idIndex.get('check'), 'click'), true);
  assert.equal(runtime.state.get('hist'), 'canBack=false');
  assert.equal(await runtime.dispatch(runtime.idIndex.get('back'), 'click'), false);
  assert.equal(runtime.currentScreen, 'main');
  const error = renderer.errors[renderer.errors.length - 1];
  assert.equal(error.code, ErrorCodes.UI_HISTORY_EMPTY);
  assert.match(error.message, /UI\.back: no previous screen in history/);
  assert.equal(error.file, 'app/main.wren');
  assert.equal(error.line, 5);
  assert.equal(error.element, '<button id="back">');
  assert.equal(error.attribute, 'on-click');

  // Navigate and come back.
  assert.equal(await runtime.dispatch(runtime.idIndex.get('toA'), 'click'), true);
  assert.equal(runtime.currentScreen, 'a');
  assert.deepEqual(runtime.history, ['main']);
  assert.equal(await runtime.dispatch(runtime.idIndex.get('backA'), 'click'), true);
  assert.equal(runtime.currentScreen, 'main');
  assert.deepEqual(runtime.history, []);
  assert.equal(runtime.errors.length, 1);
});

test('navigation failures keep the current screen, history and events intact', async () => {
  const ui = `<window title="Main">
  <column>
    <button id="goA" on-click="goA">A</button>
    <button id="goBroken" on-click="goBroken">Broken</button>
  </column>
</window>`;
  const screenA = `<window title="A">
  <column>
    <button id="brokenFromA" on-click="goBroken">Broken</button>
    <button id="backA" on-click="goBack">Back</button>
  </column>
</window>`;
  const wren = [
    'class App {',
    '  construct new() {}',
    '  goA() { UI.navigate("a") }',
    '  goBroken() { UI.navigate("broken") }',
    '  goBack() { UI.back() }',
    '}',
  ].join('\n');
  const ctx = createMemoryRuntime({
    '/mem/manifest.json': JSON.stringify({
      name: 'NavFail',
      entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
      screens: { a: 'app/a.ui', broken: 'app/broken.ui' },
    }),
    '/mem/app/main.ui': ui,
    '/mem/app/a.ui': screenA,
    '/mem/app/main.wren': wren,
  });
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);

  assert.equal(await runtime.dispatch(runtime.idIndex.get('goA'), 'click'), true);
  assert.equal(runtime.currentScreen, 'a');
  assert.deepEqual(runtime.history, ['main']);
  const treeBefore = runtime.tree;
  const destroyBefore = renderer.destroyCount;

  // navigate() to a missing file fails inside Wren: old screen stays mounted.
  assert.equal(await runtime.dispatch(runtime.idIndex.get('brokenFromA'), 'click'), false);
  assert.equal(runtime.currentScreen, 'a');
  assert.equal(runtime.tree, treeBefore);
  assert.deepEqual(runtime.history, ['main']);
  assert.equal(renderer.destroyCount, destroyBefore);
  assert.equal(runtime.events.size, 2);
  const last = renderer.errors[renderer.errors.length - 1];
  assert.equal(last.code, ErrorCodes.UI_FILE_NOT_FOUND);
  assert.equal(last.element, '<button id="brokenFromA">');

  // back() to a missing file also keeps the current screen and history entry.
  runtime.history.push('broken');
  await assert.rejects(runtime.back(), (err) => {
    assert.equal(err.code, ErrorCodes.UI_FILE_NOT_FOUND);
    return true;
  });
  assert.equal(runtime.currentScreen, 'a');
  assert.equal(runtime.tree, treeBefore);
  assert.deepEqual(runtime.history, ['main', 'broken']);
  assert.equal(renderer.destroyCount, destroyBefore);
});

// --- Embed error handling -----------------------------------------------------------

function embedFiles(mainUi, extraScreens = {}, extraFiles = {}) {
  return {
    '/mem/manifest.json': JSON.stringify({
      name: 'Embed',
      entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
      screens: extraScreens,
    }),
    '/mem/app/main.ui': mainUi,
    '/mem/app/main.wren': 'class App {\n  construct new() {}\n  noop() {}\n}\n',
    ...extraFiles,
  };
}

test('unknown embedded screen reports UI_SCREEN_NOT_FOUND with element context', async () => {
  const ctx = createMemoryRuntime(embedFiles(
    '<window>\n  <column>\n    <embed id="em" screen="nope"/>\n  </column>\n</window>',
  ));
  await assert.rejects(ctx.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_SCREEN_NOT_FOUND);
    assert.match(fields.message, /UI\.embed: unknown screen 'nope' \(available: main\)/);
    assert.equal(fields.element, '<embed id="em">');
    assert.equal(fields.attribute, 'screen');
    assert.equal(fields.line, 3);
    return true;
  });
  assert.equal(ctx.renderer.mounts.length, 0);
});

test('missing embedded UI file and missing embedded handler are reported with file and location', async () => {
  const missing = createMemoryRuntime(embedFiles(
    '<window><embed screen="w"/></window>',
    { w: 'app/missing.ui' },
  ));
  await assert.rejects(missing.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_FILE_NOT_FOUND);
    assert.equal(fields.message, 'UI file not found: app/missing.ui');
    assert.equal(fields.file, 'app/missing.ui');
    return true;
  });

  const badHandler = createMemoryRuntime(embedFiles(
    '<window><embed screen="w"/></window>',
    { w: 'app/widget.ui' },
    { '/mem/app/widget.ui': '<window>\n  <column>\n    <button id="wb" on-click="missingWidgetAction">x</button>\n  </column>\n</window>' },
  ));
  await assert.rejects(badHandler.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND);
    assert.equal(fields.file, 'app/widget.ui');
    assert.equal(fields.element, '<button id="wb">');
    assert.match(fields.message, /'missingWidgetAction' \(app\/widget\.ui:3:21\)/);
    return true;
  });
});

test('duplicate ids, bind type conflicts and embed cycles are rejected', async () => {
  const dup = createMemoryRuntime(embedFiles(
    '<window>\n  <column>\n    <text id="dup">outer</text>\n    <embed screen="w"/>\n  </column>\n</window>',
    { w: 'app/widget.ui' },
    { '/mem/app/widget.ui': '<window>\n  <column>\n    <text id="dup">inner</text>\n  </column>\n</window>' },
  ));
  await assert.rejects(dup.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_DUPLICATE_ID);
    assert.match(fields.message, /Duplicate id 'dup'/);
    assert.equal(fields.file, 'app/widget.ui');
    assert.equal(fields.line, 3);
    return true;
  });

  const conflict = createMemoryRuntime(embedFiles(
    '<window>\n  <column>\n    <text bind="flag">outer</text>\n    <embed screen="w"/>\n  </column>\n</window>',
    { w: 'app/widget.ui' },
    { '/mem/app/widget.ui': '<window>\n  <checkbox bind="flag">inner</checkbox>\n</window>' },
  ));
  await assert.rejects(conflict.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_STATE_TYPE_MISMATCH);
    assert.match(fields.message, /State 'flag' is string and cannot be bound to <checkbox> \(expects boolean\)/);
    assert.equal(fields.file, 'app/widget.ui');
    return true;
  });

  const cycle = createMemoryRuntime({
    '/mem/manifest.json': JSON.stringify({
      name: 'Cycle',
      entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
      screens: { a: 'app/a.ui', b: 'app/b.ui' },
    }),
    '/mem/app/main.ui': '<window><column><embed screen="a"/></column></window>',
    '/mem/app/main.wren': 'class App {\n  construct new() {}\n}\n',
    '/mem/app/a.ui': '<window><column><embed screen="b"/></column></window>',
    '/mem/app/b.ui': '<window><column><embed screen="a"/></column></window>',
  });
  await assert.rejects(cycle.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_EMBED_CYCLE);
    assert.match(fields.message, /Embed cycle detected: main -> a -> b -> a/);
    assert.equal(fields.file, 'app/b.ui');
    assert.equal(fields.element, '<embed>');
    assert.equal(fields.attribute, 'screen');
    return true;
  });
});

test('embed nesting deeper than the supported limit is rejected', async () => {
  const screens = {};
  const files = {
    '/mem/app/main.ui': '<window><column><embed screen="s1"/></column></window>',
    '/mem/app/main.wren': 'class App {\n  construct new() {}\n}\n',
  };
  for (let i = 1; i <= 6; i += 1) {
    screens[`s${i}`] = `app/s${i}.ui`;
    files[`/mem/app/s${i}.ui`] = i < 6
      ? `<window><column><embed screen="s${i + 1}"/></column></window>`
      : '<window><column><text>bottom</text></column></window>';
  }
  files['/mem/manifest.json'] = JSON.stringify({
    name: 'Deep',
    entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
    screens,
  });
  const ctx = createMemoryRuntime(files);
  await assert.rejects(ctx.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_EMBED_DEPTH);
    assert.match(fields.message, /maximum 5 levels/);
    return true;
  });
});
