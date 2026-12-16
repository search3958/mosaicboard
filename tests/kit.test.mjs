import test from 'node:test';
import assert from 'node:assert/strict';

import { parseUi } from '../core/parser.js';
import { validateUiTree, listOrderKeys, COLLAPSIBLE, BIND_TYPES } from '../core/validator.js';
import { MosaicError, ErrorCodes } from '../core/errors.js';
import { ICON_NAMES, isIconName } from '../core/icons.js';
import {
  StorageStore,
  createMemoryStorageBackend,
  storageNamespace,
  normalizeKey,
  coerceStorageValue,
  storageString,
} from '../core/storage.js';
import { createExampleRuntime, createMemoryRuntime, errorFields } from './helpers.mjs';

function validate(ui) {
  return validateUiTree(parseUi(ui, { file: 'test.ui' }), { file: 'test.ui' });
}

function expectError(ui, pattern) {
  try {
    validate(ui);
  } catch (err) {
    assert.ok(err instanceof MosaicError, 'a MosaicError is thrown');
    if (pattern) assert.match(err.message, pattern);
    return err;
  }
  throw new Error(`expected a validation error for: ${ui}`);
}

function manifest(extra = {}) {
  return JSON.stringify({
    name: 'MemApp',
    entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
    runtime: { logLevel: 'debug' },
    ...extra,
  });
}

function startMemory(ui, wren, extra = {}) {
  const backend = createMemoryStorageBackend();
  const ctx = createMemoryRuntime(
    {
      '/mem/manifest.json': manifest(extra.manifest),
      '/mem/app/main.ui': ui,
      '/mem/app/main.wren': wren,
      ...(extra.files ?? {}),
    },
    extra.options ?? {},
  );

  return { ...ctx, backend, files: {
    '/mem/manifest.json': manifest(extra.manifest),
    '/mem/app/main.ui': ui,
    '/mem/app/main.wren': wren,
    ...(extra.files ?? {}),
  } };
}

// --- icons ---------------------------------------------------------------------------

test('the bundled 0f8 symbol set is exposed with a name check', () => {
  assert.equal(ICON_NAMES.length, 100);
  assert.ok(ICON_NAMES.includes('add'));
  assert.ok(ICON_NAMES.includes('battery_3'));
  assert.ok(isIconName('settings'));
  assert.equal(isIconName('not_a_symbol'), false);
});

test('<icon> and icon="..." accept bundled symbols only', () => {
  const root = validate(`<window>
  <toolbar title="Inbox">
    <icon name="add"/>
    <button icon="send" icon-end="continue" variant="text">Go</button>
    <button icon="add" variant="tonal" selected="true" disabled="true" size="xl"/>
  </toolbar>
  <list><list-item icon="folder" value="a">Folder</list-item></list>
  <fab icon="add"><fab-action label="New" icon="add"/></fab>
  <bottom-nav bind="tab">
    <bottom-nav-item value="home" label="Home" icon="home"/>
    <bottom-nav-item value="me" label="Me" icon="person"/>
  </bottom-nav>
</window>`);
  assert.equal(root.tag, 'window');
  const err = expectError('<window><icon name="star_eyes"/></window>', /bundled 0f8 symbols/);
  assert.equal(err.code, ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE);
  assert.equal(err.element, '<icon>');
});

// --- new components ------------------------------------------------------------------

test('bottom-sheet, bottom-nav, toolbar and chat-bubble validate and expose runtime fields', () => {
  const root = validate(`<window>
  <column>
    <toolbar title="Inbox"><button icon="search" variant="text"/></toolbar>
    <chat-bubble side="sent" time="09:42" bind="reply">Hello</chat-bubble>
    <chat-bubble side="received" author="Mika">Hi</chat-bubble>
  </column>
  <bottom-sheet id="sheet" title="Quick actions" bind="sheetOpen" open="true">
    <text>Body</text>
  </bottom-sheet>
  <bottom-nav id="nav" bind="section">
    <bottom-nav-item value="home" label="Home" icon="home"/>
    <bottom-nav-item value="settings" label="Settings" icon="settings" to="settings"/>
  </bottom-nav>
</window>`);
  assert.ok(COLLAPSIBLE.has('bottom-sheet'));
  assert.equal(BIND_TYPES['bottom-sheet'], 'boolean');
  assert.equal(BIND_TYPES['bottom-nav'], 'string');
  assert.equal(BIND_TYPES.list, 'string');
  assert.equal(BIND_TYPES['chat-bubble'], 'string');
  assert.equal(root.children.find((c) => c.tag === 'bottom-sheet').visible, true);
});

test('bottom-nav rejects duplicate values and orphan items', () => {
  expectError(`<window><bottom-nav bind="x">
    <bottom-nav-item value="a" label="A" icon="home"/>
    <bottom-nav-item value="a" label="B" icon="home"/>
  </bottom-nav></window>`, /Duplicate value "a"/);
  expectError('<window><bottom-nav-item value="a" label="A" icon="home"/></window>', /only be used inside <bottom-nav>/);
});

test('chat-bubble rejects an unknown side', () => {
  expectError('<window><chat-bubble side="left">x</chat-bubble></window>', /"sent" or "received"/);
});

test('buttons reject a radius attribute: corners belong to the design system', () => {
  const err = expectError('<window><button radius="12">Go</button></window>', /Unknown attribute 'radius'/);
  assert.equal(err.code, ErrorCodes.UI_UNKNOWN_ATTRIBUTE);
  expectError('<window><button width="10" radius="4">x</button></window>', /Unknown attribute 'radius'/);
});

test('button size is an expressive token, not a pixel value', () => {
  expectError('<window><button size="14">x</button></window>', /must be "xs", "s", "m", "l" or "xl"/);
  expectError('<window><button variant="ghost">x</button></window>', /must be "filled"/);
  expectError('<window><button size="m" variant="filled" icon="nope">x</button></window>', /bundled 0f8 symbol/);
});

test('transition attributes are validated on windows, triggers and the manifest', async () => {
  validate('<window transition="fullscreen"><button transition="instant" to="x">x</button></window>');
  expectError('<window transition="zoom">x</window>', /"smooth", "fullscreen" or "instant"/);
  const runtime = createMemoryRuntime({
    '/mem/manifest.json': JSON.stringify({
      name: 'X', entry: { ui: 'a.ui', wren: 'a.wren' }, transition: 'zoom',
    }),
  });
  await assert.rejects(runtime.runtime.start('/mem/manifest.json'), /transition/);
});

test('sortable lists and their row keys', () => {
  const root = validate(`<window><list sortable="true" bind="order" on-change="reordered">
    <list-item value="a">A</list-item>
    <list-item value="b">B</list-item>
    <list-item>C</list-item>
  </list></window>`);
  const list = root.children[0];
  assert.deepEqual(listOrderKeys(list), ['a', 'b', 'C']);
  expectError('<window><list sortable="maybe"><list-item>a</list-item></list></window>', /"true" or "false"/);
});

test('the caret attribute is opt-in and validated', () => {
  validate('<window><input caret="smooth"/><textarea caret="native">x</textarea></window>');
  expectError('<window><input caret="animated"/></window>', /"native" or "smooth"/);
});

// --- runtime: kit example -------------------------------------------------------------

test('the kit example boots with every new component and the expected initial state', async () => {
  const ctx = createExampleRuntime('kit');
  const { runtime, renderer, logEntries } = ctx;
  await runtime.start(ctx.manifestUrl);
  assert.equal(runtime.started, true);
  assert.equal(renderer.mounts.length, 1);
  assert.equal(runtime.state.get('counter'), '0');
  assert.equal(runtime.state.get('queueOrder'), 'design,budget,launch,inbox');
  assert.equal(runtime.state.get('sheetOpen'), false);
  assert.equal(runtime.state.get('section'), 'home');
  assert.equal(runtime.idIndex.get('queue').attrs.sortable, 'true');
  assert.equal(renderer.callbacks.transition, 'smooth');
  const loaded = logEntries.find((e) => /Loaded app "Kit"/.test(e.message));
  assert.ok(loaded);
  runtime.dispose();
});

test('bottom-sheet open state, boolean coercion and on-change handler', async () => {
  const ctx = createExampleRuntime('kit');
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);
  const sheet = runtime.idIndex.get('sheet');
  runtime._uiApi.show('sheet');
  assert.equal(runtime.state.get('sheetOpen'), true);
  assert.equal(renderer.updates.at(-1).patch.visible, true);
  // The renderer reports a scrim tap / Escape as a boolean, not the string "false".
  await runtime.handleChange(sheet, false);
  assert.equal(runtime.state.get('sheetOpen'), false);
  assert.equal(runtime.state.get('status'), 'Sheet open: false');
  runtime.dispose();
});

test('a sortable list reports its new order through bind and on-change', async () => {
  const ctx = createExampleRuntime('kit');
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);
  const list = runtime.idIndex.get('queue');
  await runtime.handleChange(list, 'budget,design,launch,inbox');
  assert.equal(runtime.state.get('queueOrder'), 'budget,design,launch,inbox');
  assert.equal(runtime.state.get('orderText'), 'Order: budget,design,launch,inbox');
  const touched = renderer.updates.map((u) => [u.node.id, u.patch.value]);
  assert.ok(touched.some(([id, value]) => id === 'queue' && value === 'budget,design,launch,inbox'), JSON.stringify(touched));
  assert.ok(touched.some(([id, value]) => id === 'orderText' && value === 'Order: budget,design,launch,inbox'), JSON.stringify(touched));
  assert.equal(runtime.state.get('status'), 'Reordered');
  runtime.dispose();
});

test('bottom nav selection drives bind and on-change', async () => {
  const ctx = createExampleRuntime('kit');
  const { runtime } = ctx;
  await runtime.start(ctx.manifestUrl);
  const nav = runtime.idIndex.get('primaryNav');
  await runtime.handleChange(nav, 'details');
  assert.equal(runtime.state.get('section'), 'details');
  assert.equal(runtime.state.get('status'), 'Nav: details');
  runtime.dispose();
});

test('chat-bubble and button values update through the runtime', async () => {
  const ctx = createExampleRuntime('kit');
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);
  const reply = runtime.idIndex.get('reply');
  runtime._uiApi.set('reply', 'Reply 3', 'string');
  assert.equal(runtime.state.get('reply'), 'Reply 3');
  assert.deepEqual(renderer.updates.at(-1).patch, { value: 'Reply 3' });
  runtime.dispose();
});

test('UI.toast passes a humanised action label and runs the Wren action', async () => {
  const ctx = createExampleRuntime('kit');
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);
  const toastButton = runtime.idIndex.get('toastAction');
  await runtime.dispatch(toastButton, 'click');
  assert.equal(renderer.toasts.length, 1);
  assert.equal(renderer.toasts[0].message, 'Message archived');
  assert.equal(renderer.toasts[0].action, 'Undo');
  renderer.toasts[0].onAction();
  assert.equal(runtime.state.get('status'), 'Archive undone');
  runtime.dispose();
});

test('an unknown toast action is reported as a missing handler', async () => {
  const ctx = startMemory(
    '<window><button id="b" on-click="go">go</button></window>',
    'class App {\n  construct new() {}\n  go() { UI.toast("hi", "missingAction") }\n}\n',
  );
  await ctx.runtime.start(ctx.manifestUrl);
  await ctx.runtime.dispatch(ctx.runtime.idIndex.get('b'), 'click');
  assert.equal(ctx.renderer.toasts.length, 0);
  const error = ctx.runtime.errors.at(-1);
  assert.equal(error.code, ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND);
  assert.match(error.message, /missingAction/);
  ctx.runtime.dispose();
});

test('UI.alert is delivered to the renderer', async () => {
  const ctx = createExampleRuntime('kit');
  await ctx.runtime.start(ctx.manifestUrl);
  await ctx.runtime.dispatch(ctx.runtime.idIndex.get('alertHere'), 'click');
  assert.deepEqual(ctx.renderer.alerts, ['Everything is saved.']);
  ctx.runtime.dispose();
});

// --- storage -------------------------------------------------------------------------

test('storage normalises keys, kinds and string forms', () => {
  assert.equal(normalizeKey('note'), 'note');
  assert.throws(() => normalizeKey(''), /non-empty string/);
  assert.throws(() => normalizeKey('a'.repeat(129)), /max 128/);
  assert.throws(() => normalizeKey('bad\nkey'), /control characters/);
  assert.equal(coerceStorageValue('12', 'number'), 12);
  assert.equal(coerceStorageValue('true', 'bool'), true);
  assert.throws(() => coerceStorageValue('nope', 'number'), /invalid number/);
  assert.equal(storageString({ kind: 'bool', value: false }), 'false');
  assert.equal(storageString({ kind: 'number', value: 4 }), '4');
});

test('StorageStore prefixes keys per app and clears only its own namespace', () => {
  const backend = createMemoryStorageBackend();
  const kit = new StorageStore({ backend, namespace: 'kit' });
  const other = new StorageStore({ backend, namespace: 'other' });
  kit.set('note', 'hello');
  other.set('note', 'kept');
  other.set('flag', true, 'bool');
  assert.equal(kit.physicalKey('note'), 'mosaicboard:kit:note');
  assert.equal(kit.get('note'), 'hello');
  assert.equal(other.get('note'), 'kept');
  assert.deepEqual(kit.keys(), ['note']);
  assert.equal(kit.clear(), 1);
  assert.equal(kit.get('note'), null);
  assert.equal(other.get('note'), 'kept');
  assert.equal(other.get('flag'), 'true');
});

test('StorageStore tolerates foreign and corrupt values and quota failures', () => {
  const backend = createMemoryStorageBackend({ 'mosaicboard:app:legacy': 'plain text' });
  const store = new StorageStore({ backend, namespace: 'app' });
  const entry = store.read('legacy');
  assert.deepEqual(entry, { kind: 'string', value: 'plain text' });
  assert.equal(store.remove('missing'), true);

  const failing = new StorageStore({
    namespace: 'app',
    backend: {
      getItem: () => null,
      setItem: () => { const err = new Error('quota'); err.name = 'QuotaExceededError'; throw err; },
      removeItem: () => {},
      keys: () => [],
    },
  });
  assert.throws(() => failing.set('k', 'v'), /storage quota is full/);
});

test('storageNamespace derives a stable slug from the manifest name', () => {
  assert.equal(storageNamespace({ name: 'Kit' }), 'kit');
  assert.equal(storageNamespace({ name: 'My App / 2' }), 'my-app-2');
  assert.equal(storageNamespace({ name: '   ' }, 'fallback'), 'fallback');
  assert.equal(storageNamespace({}, 'app'), 'app');
});

test('Storage.* from Wren persists through the runtime and survives a restart', async () => {
  const ui = `<window>
    <column>
      <input id="note" bind="note"/>
      <text id="stored" bind="stored">(empty)</text>
    </column>
  </window>`;
  const wren = [
    'class App {',
    '  construct new() { UI.set("stored", Storage.get("note")) }',
    '  save() {',
    '    Storage.set("note", UI.get("note"))',
    '    UI.set("stored", Storage.get("note"))',
    '  }',
    '  forget() {',
    '    Storage.remove("note")',
    '    UI.set("stored", Storage.get("note"))',
    '  }',
    '  wipe() {',
    '    Storage.clear()',
    '    UI.set("stored", Storage.get("note"))',
    '  }',
    '  rememberCount(n) { Storage.set("count", n) }',
    '  readCount() { UI.set("stored", Storage.get("count")) }',
    '}',
    '',
  ].join('\n');
  const backend = createMemoryStorageBackend();
  const first = createMemoryRuntime(
    { '/mem/manifest.json': manifest(), '/mem/app/main.ui': ui, '/mem/app/main.wren': wren },
    { storageBackend: backend },
  );
  await first.runtime.start(first.manifestUrl);
  const app = first.runtime;
  app.handleInput(app.idIndex.get('note'), 'persist me');
  app.engine.callApp('save', 'main.wren');
  assert.equal(app.state.get('stored'), 'persist me');
  assert.equal(backend.getItem('mosaicboard:memapp:note'), JSON.stringify({ k: 'string', v: 'persist me' }));
  app.engine.callAppWithString('rememberCount', '7', 'main.wren');
  app.engine.callApp('readCount', 'main.wren');
  assert.equal(app.state.get('stored'), '7');
  app.dispose();

  // A brand new runtime with the same backend sees the stored value.
  const second = createMemoryRuntime(
    { '/mem/manifest.json': manifest(), '/mem/app/main.ui': ui, '/mem/app/main.wren': wren },
    { storageBackend: backend },
  );
  await second.runtime.start(second.manifestUrl);
  assert.equal(second.runtime.state.get('stored'), 'persist me');
  second.runtime.handleInput(second.runtime.idIndex.get('note'), 'other');
  second.runtime.engine.callApp('save', 'main.wren');
  second.runtime.engine.callApp('wipe', 'main.wren');
  assert.equal(second.runtime.state.get('stored'), '');
  assert.equal(backend.getItem('mosaicboard:memapp:note'), null);
  second.runtime.dispose();
});

test('a failing Storage call surfaces as a structured UI error', async () => {
  const ui = '<window><button id="b" on-click="boom">b</button></window>';
  const wren = 'class App {\n  construct new() {}\n  boom() { Storage.set("", "x") }\n}\n';
  const ctx = createMemoryRuntime(
    { '/mem/manifest.json': manifest(), '/mem/app/main.ui': ui, '/mem/app/main.wren': wren },
    { storageBackend: createMemoryStorageBackend() },
  );
  await ctx.runtime.start(ctx.manifestUrl);
  await ctx.runtime.dispatch(ctx.runtime.idIndex.get('b'), 'click');
  const error = ctx.runtime.errors.at(-1);
  const fields = errorFields(error);
  assert.equal(fields.code, ErrorCodes.UI_API_ERROR);
  assert.match(fields.message, /Storage\.set: key must be/);
  ctx.runtime.dispose();
});
