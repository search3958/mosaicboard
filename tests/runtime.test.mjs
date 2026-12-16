import test from 'node:test';
import assert from 'node:assert/strict';

import { MosaicError, ErrorCodes } from '../core/errors.js';
import {
  createExampleRuntime,
  createMemoryRuntime,
  FakeRenderer,
  errorFields,
  findAllNodes,
} from './helpers.mjs';

function manifest(extra = {}) {
  return JSON.stringify({
    name: 'MemApp',
    entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
    runtime: { logLevel: 'debug' },
    ...extra,
  });
}

const SIMPLE_APP_WREN = [
  'class App {',
  '  construct new() {}',
  '}',
  '',
].join('\n');

function memoryFiles(ui, wren, extra = {}) {
  return {
    '/mem/manifest.json': manifest(extra.manifest),
    '/mem/app/main.ui': ui,
    '/mem/app/main.wren': wren,
    ...(extra.files ?? {}),
  };
}

async function startMemory(ui, wren, extra = {}) {
  const ctx = createMemoryRuntime(memoryFiles(ui, wren, extra));
  await ctx.runtime.start(ctx.manifestUrl);
  return ctx;
}

// --- Counter example -----------------------------------------------------------------

test('counter example boots, renders once and wires bindings/events', async () => {
  const ctx = createExampleRuntime('counter');
  const { runtime, renderer, engine, logEntries } = ctx;
  await runtime.start(ctx.manifestUrl);

  assert.equal(runtime.started, true);
  assert.equal(renderer.mounts.length, 1);
  assert.equal(runtime.tree.tag, 'window');
  assert.equal(runtime.tree.attrs.title, 'Counter');
  assert.equal(runtime.events.size, 3);
  assert.deepEqual(runtime.state.snapshot(), { count: '0', username: '', greeting: 'Hello!' });
  assert.equal(runtime.idIndex.get('count').value, '0');
  assert.equal(runtime.idIndex.get('plus').handler, 'increment');
  assert.equal(engine.hasInstance(), true);

  const loaded = logEntries.find((e) => /Loaded app "Counter"/.test(e.message));
  assert.ok(loaded, 'startup log written');
  assert.match(loaded.message, /3 event handlers/);
  assert.equal(renderer.errors.length, 0);
});

test('plus/minus buttons call Wren and update only the bound text element', async () => {
  const ctx = createExampleRuntime('counter');
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);
  const count = runtime.idIndex.get('count');
  const plus = runtime.idIndex.get('plus');
  const minus = runtime.idIndex.get('minus');

  assert.equal(await runtime.dispatch(plus, 'click'), true);
  assert.equal(runtime.state.get('count'), '1');
  assert.equal(count.value, '1');
  assert.deepEqual(renderer.updates.map((u) => [u.node.uid, u.patch]), [[count.uid, { value: '1' }]]);
  assert.equal(renderer.mounts.length, 1, 'no full re-render happened');

  assert.equal(await runtime.dispatch(plus, 'click'), true);
  assert.equal(count.value, '2');
  assert.equal(renderer.updates.length, 2);

  assert.equal(await runtime.dispatch(minus, 'click'), true);
  assert.equal(runtime.state.get('count'), '1');
  assert.equal(count.value, '1');
  assert.deepEqual(renderer.updates[2], { node: count, patch: { value: '1' } });
  assert.equal(renderer.mounts.length, 1);
  assert.equal(runtime.errors.length, 0);
});

test('input typing syncs state and bound elements, and greet reads it from Wren', async () => {
  const ctx = createExampleRuntime('counter');
  const { runtime, renderer, logEntries } = ctx;
  await runtime.start(ctx.manifestUrl);
  const input = runtime.idIndex.get('username');
  const greeting = runtime.idIndex.get('greeting');
  const greet = runtime.idIndex.get('greet');

  renderer.updates.length = 0;
  runtime.handleInput(input, 'Alice');
  assert.equal(runtime.state.get('username'), 'Alice');
  assert.equal(input.value, 'Alice');
  assert.deepEqual(renderer.updates.map((u) => [u.node.uid, u.patch]), [[input.uid, { value: 'Alice' }]]);

  renderer.updates.length = 0;
  assert.equal(await runtime.dispatch(greet, 'click'), true);
  assert.equal(runtime.state.get('greeting'), 'Hello, Alice!');
  assert.equal(greeting.value, 'Hello, Alice!');
  assert.deepEqual(renderer.updates.map((u) => [u.node.uid, u.patch]), [[greeting.uid, { value: 'Hello, Alice!' }]]);
  assert.ok(logEntries.some((e) => e.message.includes('[UI] greeted Alice')));

  runtime.handleInput(input, '');
  assert.equal(await runtime.dispatch(greet, 'click'), true);
  assert.equal(greeting.value, 'Please enter a name.');
});

test('setting a bound element to the same value causes no renderer update', async () => {
  const ctx = createExampleRuntime('counter');
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);
  const greet = runtime.idIndex.get('greet');
  // username is empty, so greeting already is "Please enter a name." after first click
  runtime.handleInput(runtime.idIndex.get('username'), '');
  await runtime.dispatch(greet, 'click');
  renderer.updates.length = 0;
  await runtime.dispatch(greet, 'click');
  assert.equal(renderer.updates.length, 0);
});

// --- Showcase example ----------------------------------------------------------------

test('showcase: show/hide, alert, log and shared state work', async () => {
  const ctx = createExampleRuntime('showcase');
  const { runtime, renderer, logEntries } = ctx;
  await runtime.start(ctx.manifestUrl);

  const details = runtime.idIndex.get('details');
  const toggle = runtime.idIndex.get('toggle');
  const message = runtime.idIndex.get('message');
  const note = runtime.idIndex.get('note');
  const notify = runtime.idIndex.get('notify');

  assert.equal(details.visible, true);
  assert.equal(await runtime.dispatch(toggle, 'click'), true);
  assert.equal(details.visible, false);
  assert.equal(message.value, 'Details hidden');
  assert.ok(renderer.updates.some((u) => u.node === details && u.patch.visible === false));
  assert.ok(renderer.updates.some((u) => u.node === message && u.patch.value === 'Details hidden'));

  assert.equal(await runtime.dispatch(toggle, 'click'), true);
  assert.equal(details.visible, true);
  assert.equal(message.value, 'Details shown');
  assert.ok(logEntries.some((e) => e.message === '[UI] show details'));

  runtime.handleInput(note, 'bring cookies');
  assert.equal(await runtime.dispatch(notify, 'click'), true);
  assert.deepEqual(renderer.alerts, ['Note: bring cookies']);
  assert.equal(runtime.errors.length, 0);
});

test('showcase: navigation swaps the screen, tears down old events and keeps runtime state', async () => {
  const ctx = createExampleRuntime('showcase');
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);

  runtime.handleInput(runtime.idIndex.get('note'), 'persist me');
  const oldTree = runtime.tree;
  const oldEventsBefore = runtime.events.entries();
  assert.equal(runtime.events.size, 3);

  assert.equal(await runtime.dispatch(runtime.idIndex.get('openSettings'), 'click'), true);
  assert.equal(runtime.currentScreen, 'settings');
  assert.equal(runtime.uiFile, 'app/settings.ui');
  assert.equal(runtime.tree.attrs.title, 'Settings');
  assert.notEqual(runtime.tree, oldTree);
  assert.equal(renderer.destroyCount, 1);
  assert.equal(renderer.mounts.length, 2);
  // All old event bindings belonged to the removed tree and must be gone.
  assert.equal(runtime.events.size, 3);
  assert.ok(runtime.events.entries().every((b) => b.node !== oldEventsBefore[0].node));
  assert.equal(runtime.events.get(runtime.idIndex.get('bump'), 'click').handler, 'bumpVisits');

  // Shared state survives navigation and is shown on the new screen.
  const note2 = runtime.idIndex.get('note2');
  assert.equal(note2.bind, 'note');
  assert.equal(note2.value, 'persist me');
  assert.equal(runtime.idIndex.get('messages').value, 'Ready');

  assert.equal(await runtime.dispatch(runtime.idIndex.get('bump'), 'click'), true);
  assert.equal(await runtime.dispatch(runtime.idIndex.get('bump'), 'click'), true);
  assert.equal(runtime.state.get('visits'), '2');
  assert.equal(runtime.idIndex.get('messages').value, 'Ready');
  const visitsTexts = findAllNodes(runtime.tree, (n) => n.bind === 'visits');
  assert.equal(visitsTexts[0].value, '2');

  assert.equal(await runtime.dispatch(runtime.idIndex.get('readNote'), 'click'), true);
  assert.equal(runtime.idIndex.get('messages').value, 'Note is: persist me');

  // Back to main: state persists, main tree is rebuilt with current values.
  assert.equal(await runtime.dispatch(runtime.idIndex.get('back'), 'click'), true);
  assert.equal(runtime.currentScreen, 'main');
  assert.equal(runtime.uiFile, 'app/main.ui');
  assert.equal(runtime.tree.attrs.title, 'Showcase');
  assert.equal(renderer.destroyCount, 2);
  assert.equal(renderer.mounts.length, 3);
  assert.equal(runtime.idIndex.get('note').value, 'persist me');
  assert.equal(runtime.idIndex.get('message').value, 'Note is: persist me');
  assert.equal(runtime.events.size, 3);
  assert.equal(runtime.errors.length, 0);
});

// --- Example error apps --------------------------------------------------------------

test('parse error example reports file, line, column and reason', async () => {
  const ctx = createExampleRuntime('errors/parse-error');
  await assert.rejects(ctx.runtime.start(ctx.manifestUrl), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_PARSE_ERROR);
    assert.equal(fields.file, 'app/main.ui');
    assert.equal(fields.line, 3);
    assert.equal(fields.column, 40);
    assert.equal(fields.element, '</row>');
    assert.match(fields.message, /Mismatched closing tag <\/row>: expected <\/text> \(opened at line 3, column 9\)/);
    return true;
  });
  assert.equal(ctx.renderer.mounts.length, 0);
});

test('undefined handler example is rejected at startup with the handler name and location', async () => {
  const ctx = createExampleRuntime('errors/undefined-handler');
  await assert.rejects(ctx.runtime.start(ctx.manifestUrl), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND);
    assert.equal(fields.file, 'app/main.ui');
    assert.equal(fields.line, 3);
    assert.equal(fields.column, 17);
    assert.equal(fields.attribute, 'on-click');
    assert.equal(fields.element, '<button on-click="missingAction">');
    assert.match(fields.message, /not defined in class App: 'missingAction' \(app\/main\.ui:3:17\)/);
    assert.deepEqual(err.details.missing.map((m) => m.handler), ['missingAction']);
    return true;
  });
  assert.equal(ctx.renderer.mounts.length, 0);
  assert.equal(ctx.engine.hasInstance(), false);
});

test('runtime error example stays alive, reports the cause and keeps state intact', async () => {
  const ctx = createExampleRuntime('errors/runtime-error');
  const { runtime, renderer, logEntries } = ctx;
  await runtime.start(ctx.manifestUrl);
  const explode = runtime.idIndex.get('explode');

  assert.equal(await runtime.dispatch(explode, 'click'), false);
  assert.equal(renderer.errors.length, 1);
  const error = renderer.errors[0];
  const fields = errorFields(error);
  assert.equal(fields.code, ErrorCodes.UI_ELEMENT_NOT_FOUND);
  assert.match(fields.message, /UI\.set: no element or state named 'doesNotExist'/);
  assert.equal(fields.file, 'app/main.wren');
  assert.equal(fields.line, 5);
  assert.equal(fields.element, '<button id="explode">');
  assert.equal(fields.attribute, 'on-click');
  assert.match(String(fields.cause), /UI_ELEMENT_NOT_FOUND/);
  assert.equal(error.related[0], '[main line 5] in explode()');
  assert.ok(logEntries.some((e) => e.level === 'error' && e.message.includes('UI_ELEMENT_NOT_FOUND')));
  assert.equal(runtime.state.get('status'), 'Ready');

  // The app is still responsive after a failed handler.
  assert.equal(await runtime.dispatch(explode, 'click'), false);
  assert.equal(renderer.errors.length, 2);
  assert.equal(renderer.mounts.length, 1);
});

// --- Boot error handling -------------------------------------------------------------

test('missing manifest, invalid JSON and invalid manifest fields are reported', async () => {
  const missing = createMemoryRuntime({});
  await assert.rejects(missing.runtime.start('/mem/nope.json'), (err) => {
    assert.equal(err.code, ErrorCodes.MANIFEST_NOT_FOUND);
    assert.match(err.message, /Manifest file not found/);
    return true;
  });

  const badJson = createMemoryRuntime({ '/mem/manifest.json': '{ not json' });
  await assert.rejects(badJson.runtime.start('/mem/manifest.json'), (err) => {
    assert.equal(err.code, ErrorCodes.MANIFEST_INVALID);
    assert.match(err.message, /not valid JSON/);
    return true;
  });

  const badField = createMemoryRuntime({
    '/mem/manifest.json': JSON.stringify({ name: 'X', entry: { ui: 'a.ui', wren: 'a.wren' }, layout: 'nope' }),
  });
  await assert.rejects(badField.runtime.start('/mem/manifest.json'), (err) => {
    assert.equal(err.code, ErrorCodes.MANIFEST_INVALID);
    assert.match(err.message, /Unknown manifest field 'layout'/);
    return true;
  });

  const noEntry = createMemoryRuntime({ '/mem/manifest.json': JSON.stringify({ name: 'X', entry: { ui: 'a.ui' } }) });
  await assert.rejects(noEntry.runtime.start('/mem/manifest.json'), (err) => {
    assert.equal(err.code, ErrorCodes.MANIFEST_INVALID);
    assert.match(err.message, /entry\.wren/);
    return true;
  });
});

test('missing UI file and missing Wren file are reported separately', async () => {
  const missingUi = createMemoryRuntime({
    '/mem/manifest.json': JSON.stringify({ name: 'X', entry: { ui: 'app/missing.ui', wren: 'app/main.wren' } }),
    '/mem/app/main.wren': SIMPLE_APP_WREN,
  });
  await assert.rejects(missingUi.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_FILE_NOT_FOUND);
    assert.equal(fields.message, 'UI file not found: app/missing.ui');
    assert.equal(fields.file, 'app/missing.ui');
    assert.match(String(fields.cause), /File not found/);
    return true;
  });

  const missingWren = createMemoryRuntime({
    '/mem/manifest.json': JSON.stringify({ name: 'X', entry: { ui: 'app/main.ui', wren: 'app/missing.wren' } }),
    '/mem/app/main.ui': '<window><text>x</text></window>',
  });
  await assert.rejects(missingWren.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.WREN_FILE_NOT_FOUND);
    assert.equal(fields.message, 'Wren file not found: app/missing.wren');
    return true;
  });
});

test('unknown component and unknown attribute are rejected before any Wren runs', async () => {
  const unknownComponent = createMemoryRuntime(memoryFiles(
    '<window>\n  <slider/>\n</window>',
    SIMPLE_APP_WREN,
  ));
  await assert.rejects(unknownComponent.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_UNKNOWN_COMPONENT);
    assert.equal(fields.file, 'app/main.ui');
    assert.equal(fields.line, 2);
    assert.equal(fields.element, '<slider>');
    return true;
  });
  assert.equal(unknownComponent.engine.hasInstance(), false);

  const unknownAttr = createMemoryRuntime(memoryFiles(
    '<window>\n  <text shadow="1">x</text>\n</window>',
    SIMPLE_APP_WREN,
  ));
  await assert.rejects(unknownAttr.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_UNKNOWN_ATTRIBUTE);
    assert.equal(fields.attribute, 'shadow');
    assert.equal(fields.line, 2);
    return true;
  });
});

test('Wren compile error, missing App class and missing constructor are reported', async () => {
  const compile = createMemoryRuntime(memoryFiles(
    '<window><text>x</text></window>',
    'class App {\n  construct new() {}\n  broken( {\n}\n',
  ));
  await assert.rejects(compile.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.WREN_COMPILE_ERROR);
    assert.equal(fields.file, 'app/main.wren');
    assert.equal(fields.line, 3);
    return true;
  });

  const noApp = createMemoryRuntime(memoryFiles(
    '<window><text>x</text></window>',
    'class SomethingElse {\n  construct new() {}\n}\n',
  ));
  await assert.rejects(noApp.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.WREN_APP_NOT_FOUND);
    assert.equal(fields.file, 'app/main.wren');
    assert.match(fields.message, /must define class 'App'/);
    return true;
  });

  const noCtor = createMemoryRuntime(memoryFiles(
    '<window><text>x</text></window>',
    'class App {\n  hello() {}\n}\n',
  ));
  await assert.rejects(noCtor.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.WREN_APP_INSTANTIATION_ERROR);
    assert.match(fields.message, /must define a constructor 'construct new\(\)'/);
    return true;
  });
});

test('errors during App construction are reported with file and line', async () => {
  const ctx = createMemoryRuntime(memoryFiles(
    '<window><text>x</text></window>',
    'class App {\n  construct new() {\n    var a = 1\n    a.nope\n  }\n}\n',
  ));
  await assert.rejects(ctx.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.WREN_APP_INSTANTIATION_ERROR);
    assert.equal(fields.file, 'app/main.wren');
    assert.equal(fields.line, 4);
    assert.match(fields.message, /Num does not implement 'nope'/);
    return true;
  });
  assert.equal(ctx.renderer.mounts.length, 0);
});

// --- UI API semantics -----------------------------------------------------------------

const API_UI = `<window title="Api">
    <column>
        <text id="label" bind="label">start</text>
        <text id="mirror" bind="name">-</text>
        <input id="name" bind="name" placeholder="Name"/>
        <input id="free" placeholder="Raw"/>
        <button id="readSet" on-click="readAndSet">read</button>
        <button id="badGet" on-click="badGet">badGet</button>
        <button id="badSet" on-click="badSet">badSet</button>
        <button id="badType" on-click="badType">badType</button>
        <button id="badContainer" on-click="badContainer">badContainer</button>
        <button id="badNav" on-click="badNav">badNav</button>
        <button id="toggle" on-click="toggle">toggle</button>
        <column id="box"/>
    </column>
</window>`;

const API_WREN = [
  'class App {',
  '  construct new() {',
  '    _hidden = false',
  '  }',
  '  readAndSet() {',
  '    var v = UI.get("name")',
  '    UI.set("label", "got:" + v)',
  '    UI.alert("hi " + v)',
  '    UI.log("done")',
  '  }',
  '  badGet() {',
  '    UI.get("missing")',
  '  }',
  '  badSet() {',
  '    UI.set("missing", "x")',
  '  }',
  '  badType() {',
  '    UI.set("label", 42)',
  '  }',
  '  badContainer() {',
  '    UI.set("box", "x")',
  '  }',
  '  badNav() {',
  '    UI.navigate("nope")',
  '  }',
  '  toggle() {',
  '    if (_hidden) {',
  '      UI.show("label")',
  '    } else {',
  '      UI.hide("label")',
  '    }',
  '    _hidden = !_hidden',
  '  }',
  '}',
  '',
].join('\n');

test('UI.get/UI.set/UI.alert/UI.log via element ids update only the target element', async () => {
  const ctx = await startMemory(API_UI, API_WREN);
  const { runtime, renderer, logEntries } = ctx;
  runtime.handleInput(runtime.idIndex.get('name'), 'Bob');
  assert.equal(runtime.state.get('name'), 'Bob');
  assert.equal(runtime.idIndex.get('mirror').value, 'Bob');
  assert.equal(runtime.idIndex.get('name').value, 'Bob');

  renderer.updates.length = 0;
  assert.equal(await runtime.dispatch(runtime.idIndex.get('readSet'), 'click'), true);
  assert.equal(runtime.state.get('label'), 'got:Bob');
  assert.equal(runtime.idIndex.get('label').value, 'got:Bob');
  assert.deepEqual(renderer.updates.map((u) => [u.node.uid, u.patch]), [[runtime.idIndex.get('label').uid, { value: 'got:Bob' }]]);
  assert.deepEqual(renderer.alerts, ['hi Bob']);
  assert.ok(logEntries.some((e) => e.message === '[UI] done'));
});

test('unbound input keeps its own value and UI.get reads it back', async () => {
  const ctx = await startMemory(API_UI, API_WREN);
  const { runtime, renderer } = ctx;
  const free = runtime.idIndex.get('free');
  runtime.handleInput(free, 'raw text');
  assert.equal(free.value, 'raw text');
  assert.equal(runtime._uiGet('free'), 'raw text');
  assert.equal(runtime.state.has('free'), false);
  assert.equal(renderer.updates.length, 0);
});

test('UI.show/UI.hide patch visibility and are no-ops when nothing changes', async () => {
  const ctx = await startMemory(API_UI, API_WREN);
  const { runtime, renderer } = ctx;
  const label = runtime.idIndex.get('label');
  const toggle = runtime.idIndex.get('toggle');
  renderer.updates.length = 0;
  assert.equal(await runtime.dispatch(toggle, 'click'), true);
  assert.equal(label.visible, false);
  assert.deepEqual(renderer.updates, [{ node: label, patch: { visible: false } }]);
  assert.equal(await runtime.dispatch(toggle, 'click'), true);
  assert.equal(label.visible, true);
  assert.deepEqual(renderer.updates[1], { node: label, patch: { visible: true } });

  runtime._uiApi.show('label'); // already visible: no update
  assert.equal(renderer.updates.length, 2);
  assert.throws(() => runtime._uiApi.hide('missing'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_ELEMENT_NOT_FOUND);
    assert.match(fields.message, /UI\.hide: element 'missing' not found/);
    return true;
  });
});

test('UI API errors carry element/attribute context and correct codes', async () => {
  const ctx = await startMemory(API_UI, API_WREN);
  const { runtime, renderer } = ctx;

  const cases = [
    ['badGet', ErrorCodes.UI_ELEMENT_NOT_FOUND, /UI\.get: no element or state named 'missing'/, 12],
    ['badSet', ErrorCodes.UI_ELEMENT_NOT_FOUND, /UI\.set: no element or state named 'missing'/, 15],
    ['badType', ErrorCodes.UI_STATE_TYPE_MISMATCH, /State 'label' expects string, got number \(42\)/, 18],
    ['badContainer', ErrorCodes.UI_ELEMENT_NOT_VALUE_BEARING, /UI\.set: element 'box' \(<column>\) does not hold a value/, 21],
    ['badNav', ErrorCodes.UI_SCREEN_NOT_FOUND, /UI\.navigate: unknown screen 'nope' \(available: main\)/, 24],
  ];

  for (const [id, code, pattern, line] of cases) {
    const before = renderer.errors.length;
    assert.equal(await runtime.dispatch(runtime.idIndex.get(id), 'click'), false, id);
    assert.equal(renderer.errors.length, before + 1, id);
    const fields = errorFields(renderer.errors[renderer.errors.length - 1]);
    assert.equal(fields.code, code, id);
    assert.match(fields.message, pattern, id);
    assert.equal(fields.file, 'app/main.wren', id);
    assert.equal(fields.line, line, id);
    assert.equal(fields.element, `<button id="${id}">`, id);
    assert.equal(fields.attribute, 'on-click', id);
  }
  // State was not changed by failed writes.
  assert.equal(runtime.state.get('label'), 'start');
});

test('failed navigate() call throws and keeps the previous screen mounted', async () => {
  const ctx = await startMemory(API_UI, API_WREN, {
    manifest: { screens: { broken: 'app/broken.ui' } },
  });
  const { runtime, renderer } = ctx;
  const treeBefore = runtime.tree;
  await assert.rejects(runtime.navigate('broken'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_FILE_NOT_FOUND);
    assert.equal(fields.message, 'UI file not found: app/broken.ui');
    return true;
  });
  assert.equal(runtime.tree, treeBefore);
  assert.equal(renderer.destroyCount, 0);
  assert.equal(runtime.events.size, 7);
  assert.equal(runtime.currentScreen, 'main');
});

test('navigate failure inside a Wren handler keeps the old screen and adds element context', async () => {
  const ui = `<window title="Nav">
    <column>
      <text id="label" bind="label">start</text>
      <button id="goBroken" on-click="goBroken">go</button>
    </column>
  </window>`;
  const wren = [
    'class App {',
    '  construct new() {}',
    '  goBroken() {',
    '    UI.navigate("broken")',
    '  }',
    '}',
  ].join('\n');
  const ctx = await startMemory(ui, wren, { manifest: { screens: { broken: 'app/broken.ui' } } });
  const { runtime, renderer } = ctx;
  const treeBefore = runtime.tree;
  assert.equal(await runtime.dispatch(runtime.idIndex.get('goBroken'), 'click'), false);
  const last = renderer.errors[renderer.errors.length - 1];
  const fields = errorFields(last);
  assert.equal(fields.code, ErrorCodes.UI_FILE_NOT_FOUND);
  assert.equal(fields.message, 'UI file not found: app/broken.ui');
  assert.equal(fields.element, '<button id="goBroken">');
  assert.equal(fields.attribute, 'on-click');
  assert.equal(runtime.tree, treeBefore);
  assert.equal(renderer.destroyCount, 0);
  assert.equal(renderer.mounts.length, 1);
  assert.equal(runtime.events.size, 1);
  assert.equal(runtime.currentScreen, 'main');
});

test('renderer mount failure becomes RENDER_ERROR', async () => {
  const ctx = createMemoryRuntime(memoryFiles('<window><text>x</text></window>', SIMPLE_APP_WREN));
  ctx.renderer.mount = () => { throw new Error('DOM exploded'); };
  await assert.rejects(ctx.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.RENDER_ERROR);
    assert.equal(fields.file, 'app/main.ui');
    assert.match(fields.message, /Renderer failed to render <window>: DOM exploded/);
    assert.equal(fields.cause, 'DOM exploded');
    return true;
  });
});

test('renderer update failure becomes a reported RENDER_ERROR without crashing', async () => {
  const ctx = await startMemory(API_UI, API_WREN);
  const { runtime, renderer } = ctx;
  renderer.updateElement = () => { throw new Error('paint failed'); };
  assert.equal(await runtime.dispatch(runtime.idIndex.get('toggle'), 'click'), true);
  const last = renderer.errors[renderer.errors.length - 1];
  const fields = errorFields(last);
  assert.equal(fields.code, ErrorCodes.RENDER_ERROR);
  assert.match(fields.message, /Renderer failed to update <text>: paint failed/);
  assert.equal(fields.element, '<text id="label">');
  assert.equal(runtime.errors.length, 1);
});

test('dispatch before start is reported and returns false', async () => {
  const ctx = createMemoryRuntime(memoryFiles('<window><text>x</text></window>', SIMPLE_APP_WREN));
  const node = { tag: 'button', uid: 'e9', attrs: {}, location: { file: 'f.ui', line: 1, column: 1 } };
  assert.equal(await ctx.runtime.dispatch(node, 'click'), false);
  assert.equal(ctx.renderer.errors.length, 1);
  const fields = errorFields(ctx.renderer.errors[0]);
  assert.equal(fields.code, ErrorCodes.RUNTIME_NOT_STARTED);
  assert.match(fields.message, /Cannot dispatch 'click': runtime is not started/);
});

test('dispatch on an element without a registered event reports an error', async () => {
  const ctx = await startMemory(API_UI, API_WREN);
  const { runtime, renderer } = ctx;
  const text = runtime.idIndex.get('label');
  assert.equal(await runtime.dispatch(text, 'click'), false);
  const fields = errorFields(renderer.errors[renderer.errors.length - 1]);
  assert.equal(fields.code, ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND);
  assert.match(fields.message, /No 'click' event is registered on <text id="label">/);
});

test('dispose tears down renderer, events, subscriptions and the Wren VM', async () => {
  const ctx = createExampleRuntime('counter');
  const { runtime, renderer, engine } = ctx;
  await runtime.start(ctx.manifestUrl);
  runtime.dispose();
  assert.equal(runtime.started, false);
  assert.equal(runtime.events.size, 0);
  assert.equal(renderer.destroyCount, 1);
  assert.equal(engine.started, false);
  // State subscriptions were removed: changing state manually must not call the renderer.
  const before = renderer.updates.length;
  runtime.state.set('count', '99');
  assert.equal(renderer.updates.length, before);
});
