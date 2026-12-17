import test from 'node:test';
import assert from 'node:assert/strict';

import { ErrorCodes } from '../core/errors.js';
import { createMemoryRuntime, errorFields } from './helpers.mjs';

function waitFor(predicate, { timeoutMs = 3000, intervalMs = 5 } = {}) {
  return new Promise((resolve, reject) => {
    const started = Date.now();
    const tick = () => {
      let ok = false;
      try { ok = predicate(); } catch { ok = false; }
      if (ok) return resolve();
      if (Date.now() - started > timeoutMs) return reject(new Error('waitFor timed out'));
      setTimeout(tick, intervalMs);
    };
    tick();
  });
}

const DEFAULT_UI = `<window title="Dom">
  <column id="box">
    <text id="title">Initial</text>
    <text id="status" bind="status">idle</text>
    <button id="btn" on-click="run">Run</button>
    <input id="field" bind="field"/>
    <list id="list"><list-item id="row1" value="a">Row A</list-item></list>
  </column>
</window>`;

function manifest(extra = {}) {
  return JSON.stringify({
    name: 'DomApp',
    entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
    runtime: { logLevel: 'debug' },
    ...extra,
  });
}

function buildWren(methods = []) {
  return [
    'class App {',
    '  construct new() {}',
    '  run() { }',
    '  onDynClick() { UI.set("status", "dyn-click") }',
    '  onDynInput() { UI.set("status", "dyn-input:" + UI.get("dynInput")) }',
    '  onDynChange() { UI.set("status", "dyn-change:" + UI.get("dynInput")) }',
    '  onDynToggle() { UI.set("status", "dyn-toggle:" + UI.get("dynCheck")) }',
    '  beforeClicked() { UI.set("status", "before-clicked") }',
    '  rowClicked() { UI.set("status", "row-clicked") }',
    ...methods,
    '}',
    '',
  ].join('\n');
}

async function startDom({ ui = DEFAULT_UI, methods = [], wren = null, manifestExtra = {} } = {}) {
  const files = {
    '/mem/manifest.json': manifest(manifestExtra),
    '/mem/app/main.ui': ui,
    '/mem/app/main.wren': wren ?? buildWren(methods),
  };
  const ctx = createMemoryRuntime(files);
  await ctx.runtime.start(ctx.manifestUrl);
  return ctx;
}

async function callWeb(runtime, op, a = '', b = '', c = '', d = '', e = '') {
  return runtime._uiApi.web(op, a, b, c, d, e);
}

// --- creation & fragment validation -------------------------------------------------

test('DOM.create creates a detached element that can be inspected and attached', async () => {
  const { runtime, renderer } = await startDom();
  const { DOM_OPS } = await import('../core/platform.js').then((m) => ({ DOM_OPS: m.WEB_OPS }));

  assert.equal(await callWeb(runtime, DOM_OPS.DOM_CREATE, 'text', 'created'), 'created');
  assert.equal(runtime.idIndex.has('created'), false, 'detached nodes are not in the mounted id index');
  assert.equal(await callWeb(runtime, DOM_OPS.DOM_EXISTS, 'created'), true);
  assert.equal(await callWeb(runtime, DOM_OPS.DOM_EXISTS, 'nope'), false);
  assert.equal(await callWeb(runtime, DOM_OPS.DOM_PARENT, 'created'), '');
  await callWeb(runtime, DOM_OPS.DOM_SET_TEXT, 'created', 'Created label');
  assert.equal(await callWeb(runtime, DOM_OPS.DOM_GET_TEXT, 'created'), 'Created label');

  await callWeb(runtime, DOM_OPS.DOM_APPEND, 'box', 'created');
  assert.equal(runtime.idIndex.get('created').parent, runtime.idIndex.get('box'));
  assert.equal(await callWeb(runtime, DOM_OPS.DOM_EXISTS, 'created'), true);
  assert.equal(await callWeb(runtime, DOM_OPS.DOM_PARENT, 'created'), 'box');
  assert.deepEqual(JSON.parse(await callWeb(runtime, DOM_OPS.DOM_CHILDREN, 'box')),
    ['title', 'status', 'btn', 'field', 'list', 'created']);
  const inserted = renderer.inserted[renderer.inserted.length - 1];
  assert.equal(inserted.parent, runtime.idIndex.get('box'));
  assert.deepEqual(inserted.nodes.map((n) => n.id), ['created']);
});

test('DOM.create validates component tags, ids and required attributes', async () => {
  const { runtime } = await startDom();
  const OPS = (await import('../core/platform.js')).WEB_OPS;
  assert.throws(() => runtime._uiApi.web(OPS.DOM_CREATE, 'nope', 'x'), (err) => err.code === ErrorCodes.UI_UNKNOWN_COMPONENT);
  assert.throws(() => runtime._uiApi.web(OPS.DOM_CREATE, 'text', ''), (err) => err.code === ErrorCodes.UI_API_ERROR);
  // image requires src; a missing attribute is the validator's normal error
  assert.throws(() => runtime._uiApi.web(OPS.DOM_CREATE, 'image', 'img1'), (err) => err.code === ErrorCodes.UI_MISSING_ATTRIBUTE);
  // window is root-only
  assert.throws(() => runtime._uiApi.web(OPS.DOM_CREATE, 'window', 'w1'), (err) => err.code === ErrorCodes.UI_INVALID_CHILD);
  // components that cannot carry an id cannot be created this way
  assert.throws(() => runtime._uiApi.web(OPS.DOM_CREATE, 'tab', 't1'), (err) => err.code === ErrorCodes.UI_UNKNOWN_ATTRIBUTE);
  // duplicate id against the mounted screen
  assert.throws(() => runtime._uiApi.web(OPS.DOM_CREATE, 'text', 'title'), (err) => err.code === ErrorCodes.UI_DUPLICATE_ID);
});

test('DOM.createFromXml parses fragments through the validator and enforces constraints', async () => {
  const { runtime } = await startDom();
  const OPS = (await import('../core/platform.js')).WEB_OPS;
  const id = await callWeb(runtime, OPS.DOM_CREATE_XML, '<button id="xmlBtn" variant="tonal" on-click="run">XML</button>');
  assert.equal(id, 'xmlBtn');
  assert.equal(runtime._lookupNode('xmlBtn').attrs.variant, 'tonal');
  assert.equal(runtime._lookupNode('xmlBtn').handler, 'run');
  // reserved attribute radius is rejected
  assert.throws(() => runtime._uiApi.web(OPS.DOM_CREATE_XML, '<button id="r" radius="4">x</button>'),
    (err) => err.code === ErrorCodes.UI_UNKNOWN_ATTRIBUTE);
  // unknown attribute value
  assert.throws(() => runtime._uiApi.web(OPS.DOM_CREATE_XML, '<button id="v" variant="ghost">x</button>'),
    (err) => err.code === ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE);
  // detached orphans are allowed (the parent is checked on attach), but a
  // nested orphan is still rejected by the document rules
  const orphan = await callWeb(runtime, OPS.DOM_CREATE_XML, '<list-item id="o" value="o">Orphan</list-item>');
  assert.equal(orphan, 'o');
  assert.throws(() => runtime._uiApi.web(OPS.DOM_CREATE_XML, '<column id="g"><tab value="t">T</tab></column>'),
    (err) => err.code === ErrorCodes.UI_INVALID_CHILD);
  // missing id on the root fragment
  assert.throws(() => runtime._uiApi.web(OPS.DOM_CREATE_XML, '<text>no id</text>'), (err) => err.code === ErrorCodes.UI_API_ERROR);
  // multiple roots are rejected
  assert.throws(() => runtime._uiApi.web(OPS.DOM_CREATE_XML, '<text id="a">a</text><text id="b">b</text>'),
    (err) => err.code === ErrorCodes.UI_API_ERROR);
  // duplicate ids inside one fragment
  assert.throws(() => runtime._uiApi.web(OPS.DOM_CREATE_XML, '<column id="g"><text id="same">a</text><text id="same">b</text></column>'),
    (err) => err.code === ErrorCodes.UI_DUPLICATE_ID);
  // embed cannot be added dynamically
  assert.throws(() => runtime._uiApi.web(OPS.DOM_CREATE_XML, '<embed id="e" screen="x"/>'), (err) => err.code === ErrorCodes.UI_API_ERROR);
});

// --- insert / prepend / insertBefore / replace / remove / clear / setContent ---------

test('DOM.append/prepend/insertBefore insert XML fragments in the right order with handlers', async () => {
  const { runtime, renderer } = await startDom();
  const OPS = (await import('../core/platform.js')).WEB_OPS;

  assert.equal(await runtime.dispatch(runtime.idIndex.get('btn'), 'click'), true);

  // append two sibling elements from one XML fragment
  await callWeb(runtime, OPS.DOM_APPEND, 'box', '<text id="tail1">T1</text><text id="tail2">T2</text>');
  assert.equal(runtime.idIndex.has('tail1'), true);
  assert.equal(runtime.idIndex.has('tail2'), true);
  assert.deepEqual(JSON.parse(await callWeb(runtime, OPS.DOM_CHILDREN, 'box')),
    ['title', 'status', 'btn', 'field', 'list', 'tail1', 'tail2']);
  assert.equal(renderer.inserted.length, 1);

  await callWeb(runtime, OPS.DOM_PREPEND, 'box', '<badge id="head">H</badge>');
  assert.deepEqual(JSON.parse(await callWeb(runtime, OPS.DOM_CHILDREN, 'box'))[0], 'head');

  await callWeb(runtime, OPS.DOM_INSERT_BEFORE, 'box', 'tail2', '<button id="middle" on-click="beforeClicked">Mid</button>');
  const children = JSON.parse(await callWeb(runtime, OPS.DOM_CHILDREN, 'box'));
  assert.deepEqual(children, ['head', 'title', 'status', 'btn', 'field', 'list', 'tail1', 'middle', 'tail2']);
  const middle = runtime.idIndex.get('middle');
  assert.equal(middle.handler, 'beforeClicked');
  assert.equal(runtime.events.get(middle, 'click').handler, 'beforeClicked');
  assert.equal(await runtime.dispatch(middle, 'click'), true);
  assert.equal(runtime.state.get('status'), 'before-clicked');

  // insertBefore with a reference that is not a direct child is rejected
  assert.throws(() => runtime._uiApi.web(OPS.DOM_INSERT_BEFORE, 'box', 'no-such', '<text id="z">z</text>'),
    (err) => err.code === ErrorCodes.UI_ELEMENT_NOT_FOUND);
  // reference that exists but is not a direct child (element inside list)
  assert.throws(() => runtime._uiApi.web(OPS.DOM_INSERT_BEFORE, 'box', 'row1', '<text id="z2">z</text>'),
    (err) => err.code === ErrorCodes.UI_API_ERROR);
});

test('DOM insertion rejects invalid child/parent relationships and duplicate values', async () => {
  const { runtime } = await startDom();
  const OPS = (await import('../core/platform.js')).WEB_OPS;
  // text fragment cannot be inserted into a plain container
  assert.throws(() => runtime._uiApi.web(OPS.DOM_APPEND, 'box', '<text id="t">x</text> stray'),
    (err) => err.code === ErrorCodes.UI_INVALID_CHILD);
  assert.throws(() => runtime._uiApi.web(OPS.DOM_SET_CONTENT, 'box', 'plain text'),
    (err) => err.code === ErrorCodes.UI_INVALID_CHILD);
  // leaf cannot contain child elements
  assert.throws(() => runtime._uiApi.web(OPS.DOM_APPEND, 'btn', '<text id="inside">x</text>'),
    (err) => err.code === ErrorCodes.UI_INVALID_CHILD);
  // list-item only in list; option only in select
  assert.throws(() => runtime._uiApi.web(OPS.DOM_APPEND, 'box', '<list-item id="li">x</list-item>'),
    (err) => err.code === ErrorCodes.UI_INVALID_CHILD);
  assert.throws(() => runtime._uiApi.web(OPS.DOM_APPEND, 'box', '<option id="op" value="a">A</option>'),
    (err) => err.code === ErrorCodes.UI_INVALID_CHILD);
  // duplicate id against existing node
  assert.throws(() => runtime._uiApi.web(OPS.DOM_APPEND, 'box', '<text id="title">dup</text>'),
    (err) => err.code === ErrorCodes.UI_DUPLICATE_ID);
  // list-item can be appended to a list
  await callWeb(runtime, OPS.DOM_APPEND, 'list', '<list-item id="row2" value="b">Row B</list-item>');
  assert.equal(runtime.idIndex.has('row2'), true);
});

test('DOM operations enforce duplicate values on value-list widgets', async () => {
  const ui = `<window title="Dom"><column id="box">
    <select id="sel"><option value="a">A</option></select>
    <tabs id="tabs"><tab value="one">One</tab></tabs>
  </column></window>`;
  const { runtime } = await startDom({ ui });
  const OPS = (await import('../core/platform.js')).WEB_OPS;
  assert.throws(() => runtime._uiApi.web(OPS.DOM_SET_CONTENT, 'sel', '<option value="a">A1</option><option value="a">A2</option>'),
    (err) => err.code === ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE && /Duplicate value "a"/.test(err.message));
  assert.throws(() => runtime._uiApi.web(OPS.DOM_SET_CONTENT, 'tabs', '<tab value="one">1</tab><tab value="one">2</tab>'),
    (err) => err.code === ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE);
  // removing the only option is rejected, replacing it with a different value works
  assert.throws(() => runtime._uiApi.web(OPS.DOM_SET_CONTENT, 'sel', ''), (err) => err.code === ErrorCodes.UI_INVALID_CHILD);
  await callWeb(runtime, OPS.DOM_SET_CONTENT, 'sel', '<option value="b">B</option>');
  assert.equal(runtime.idIndex.get('sel').children[0].attrs.value, 'b');
});

test('DOM.replace swaps a node (and allows reusing the same id), DOM.remove cleans up', async () => {
  const { runtime, renderer } = await startDom();
  const OPS = (await import('../core/platform.js')).WEB_OPS;

  await callWeb(runtime, OPS.DOM_REPLACE, 'title', '<text id="title">Replaced title</text>');
  const children = JSON.parse(await callWeb(runtime, OPS.DOM_CHILDREN, 'box'));
  assert.deepEqual(children, ['title', 'status', 'btn', 'field', 'list']);
  assert.equal(runtime.idIndex.get('title').value, 'Replaced title');
  assert.equal(await callWeb(runtime, OPS.DOM_GET_TEXT, 'title'), 'Replaced title');
  assert.ok(renderer.refreshed.some((node) => node.id === 'box'));

  await callWeb(runtime, OPS.DOM_REPLACE, 'title', '<badge id="title2">Badge</badge>');
  assert.equal(runtime.idIndex.has('title'), false);
  assert.equal(runtime.idIndex.has('title2'), true);
  assert.equal(await callWeb(runtime, OPS.DOM_PARENT, 'title2'), 'box');

  await callWeb(runtime, OPS.DOM_REMOVE, 'title2');
  assert.equal(runtime.idIndex.has('title2'), false);
  assert.equal(await callWeb(runtime, OPS.DOM_EXISTS, 'title2'), false);
  assert.equal(renderer.removed.some((node) => node.id === 'title2'), true);

  // removing the last list-item would leave <list> without children -> validator error
  assert.throws(() => runtime._uiApi.web(OPS.DOM_REMOVE, 'row1'), (err) => err.code === ErrorCodes.UI_INVALID_CHILD);
});

test('DOM.clear and DOM.setContent replace children of containers and text of leaves', async () => {
  const { runtime, renderer } = await startDom();
  const OPS = (await import('../core/platform.js')).WEB_OPS;

  // leaf with text content accepts a text fragment and updates its value
  await callWeb(runtime, OPS.DOM_SET_CONTENT, 'title', 'Hello &lt;b&gt;');
  assert.equal(runtime.idIndex.get('title').value, 'Hello <b>');
  assert.equal(await callWeb(runtime, OPS.DOM_GET_TEXT, 'title'), 'Hello <b>');

  // clearing a childrenOnly parent is rejected (constraints preserved)
  assert.throws(() => runtime._uiApi.web(OPS.DOM_CLEAR, 'list'), (err) => err.code === ErrorCodes.UI_INVALID_CHILD);

  await callWeb(runtime, OPS.DOM_SET_CONTENT, 'box', '<text id="only">Only child</text>');
  assert.deepEqual(JSON.parse(await callWeb(runtime, OPS.DOM_CHILDREN, 'box')), ['only']);
  assert.equal(runtime.idIndex.has('btn'), false, 'old children are deactivated');
  assert.equal(runtime.idIndex.has('only'), true);

  await callWeb(runtime, OPS.DOM_CLEAR, 'box');
  assert.deepEqual(JSON.parse(await callWeb(runtime, OPS.DOM_CHILDREN, 'box')), []);
  assert.equal(runtime.idIndex.has('only'), false);
  assert.ok(renderer.refreshed.some((node) => node.id === 'box'));

  // setContent with XML is an innerHTML-like operation for containers
  await callWeb(runtime, OPS.DOM_SET_CONTENT, 'box', '<text id="a">A</text><button id="b" on-click="run">B</button>');
  assert.deepEqual(JSON.parse(await callWeb(runtime, OPS.DOM_CHILDREN, 'box')), ['a', 'b']);
  assert.equal(await callWeb(runtime, OPS.DOM_GET_TEXT, 'a'), 'A');

});

test('DOM replacement verifies handler existence, bind types and duplicate ids before mutating', async () => {
  const { runtime } = await startDom();
  const OPS = (await import('../core/platform.js')).WEB_OPS;

  const before = JSON.parse(await callWeb(runtime, OPS.DOM_CHILDREN, 'box'));
  assert.throws(() => runtime._uiApi.web(OPS.DOM_APPEND, 'box', '<button id="badH" on-click="missingHandler">x</button>'),
    (err) => err.code === ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND);
  // bind type conflict (status is a string state)
  assert.throws(() => runtime._uiApi.web(OPS.DOM_APPEND, 'box', '<checkbox id="badB" bind="status">x</checkbox>'),
    (err) => err.code === ErrorCodes.UI_STATE_TYPE_MISMATCH);
  assert.deepEqual(JSON.parse(await callWeb(runtime, OPS.DOM_CHILDREN, 'box')), before);
  assert.equal(await callWeb(runtime, OPS.DOM_EXISTS, 'badH'), false);
});

// --- attributes & text --------------------------------------------------------------

test('DOM.setAttr / getAttr / removeAttr validate, refresh and keep runtime annotations in sync', async () => {
  const { runtime, renderer } = await startDom();
  const OPS = (await import('../core/platform.js')).WEB_OPS;

  assert.equal(await callWeb(runtime, OPS.DOM_GET_ATTR, 'btn', 'variant'), '');
  await callWeb(runtime, OPS.DOM_SET_ATTR, 'btn', 'variant', 'tonal');
  assert.equal(runtime.idIndex.get('btn').attrs.variant, 'tonal');
  assert.equal(await callWeb(runtime, OPS.DOM_GET_ATTR, 'btn', 'variant'), 'tonal');
  assert.ok(renderer.refreshed.some((node) => node.id === 'btn'));

  await callWeb(runtime, OPS.DOM_SET_ATTR, 'btn', 'disabled', true);
  assert.equal(runtime.idIndex.get('btn').attrs.disabled, 'true');
  assert.equal(runtime.idIndex.get('btn').disabled, true);
  await callWeb(runtime, OPS.DOM_REMOVE_ATTR, 'btn', 'disabled');
  assert.equal(runtime.idIndex.get('btn').attrs.disabled, undefined);
  assert.equal(runtime.idIndex.get('btn').disabled, false);

  await callWeb(runtime, OPS.DOM_SET_ATTR, 'field', 'placeholder', 'Type here');
  assert.equal(await callWeb(runtime, OPS.DOM_GET_ATTR, 'field', 'placeholder'), 'Type here');

  // reserved presentation attribute is rejected (corners belong to the design system)
  assert.throws(() => runtime._uiApi.web(OPS.DOM_SET_ATTR, 'btn', 'radius', '12'),
    (err) => err.code === ErrorCodes.UI_UNKNOWN_ATTRIBUTE);
  // invalid value is rejected by the validator
  assert.throws(() => runtime._uiApi.web(OPS.DOM_SET_ATTR, 'btn', 'variant', 'ghost'),
    (err) => err.code === ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE);
  // removing a required attribute is rejected
  assert.throws(() => runtime._uiApi.web(OPS.DOM_SET_ATTR, 'btn', 'unknown', 'x'),
    (err) => err.code === ErrorCodes.UI_UNKNOWN_ATTRIBUTE);
  assert.throws(() => runtime._uiApi.web(OPS.DOM_REMOVE_ATTR, 'btn', 'radius'),
    (err) => err.code === ErrorCodes.UI_UNKNOWN_ATTRIBUTE);

  // on-click attribute: valid handler attaches an event, missing handler is rejected
  assert.throws(() => runtime._uiApi.web(OPS.DOM_SET_ATTR, 'btn', 'on-click', 'nopeHandler'),
    (err) => err.code === ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND);
  await callWeb(runtime, OPS.DOM_SET_ATTR, 'btn', 'on-click', 'onDynClick');
  assert.equal(runtime.idIndex.get('btn').handler, 'onDynClick');
  assert.equal(runtime.events.get(runtime.idIndex.get('btn'), 'click').handler, 'onDynClick');
  assert.equal(await runtime.dispatch(runtime.idIndex.get('btn'), 'click'), true);
  assert.equal(runtime.state.get('status'), 'dyn-click');
  await callWeb(runtime, OPS.DOM_REMOVE_ATTR, 'btn', 'on-click');
  assert.equal(runtime.idIndex.get('btn').handler, null);
  assert.equal(runtime.events.has(runtime.idIndex.get('btn'), 'click'), false);

  // id rename updates the id index and lets DOM lookups use the new id
  await callWeb(runtime, OPS.DOM_SET_ATTR, 'title', 'id', 'headline');
  assert.equal(runtime.idIndex.has('title'), false);
  assert.equal(runtime.idIndex.has('headline'), true);
  assert.equal(await callWeb(runtime, OPS.DOM_PARENT, 'headline'), 'box');
  assert.throws(() => runtime._uiApi.web(OPS.DOM_SET_ATTR, 'headline', 'id', 'box'),
    (err) => err.code === ErrorCodes.UI_DUPLICATE_ID);
});

test('DOM.setText/getText updates text, labels and bound state', async () => {
  const { runtime, renderer } = await startDom();
  const OPS = (await import('../core/platform.js')).WEB_OPS;

  await callWeb(runtime, OPS.DOM_SET_TEXT, 'title', 'New title');
  assert.equal(runtime.idIndex.get('title').value, 'New title');
  assert.equal(await callWeb(runtime, OPS.DOM_GET_TEXT, 'title'), 'New title');
  assert.ok(renderer.textUpdates.includes(runtime.idIndex.get('title')));

  // setting text on a container is rejected (only text-bearing components accept it)
  assert.throws(() => runtime._uiApi.web(OPS.DOM_SET_TEXT, 'box', 'nope'), (err) => err.code === ErrorCodes.UI_INVALID_CHILD);

  // bound text syncs through the state store and updates again when state changes
  await callWeb(runtime, OPS.DOM_SET_TEXT, 'status', 'bound-text');
  assert.equal(runtime.state.get('status'), 'bound-text');
  runtime.state.set('status', 'from-state');
  assert.equal(runtime.idIndex.get('status').value, 'from-state');

  // text on a list-item keeps its trailing element children
  await callWeb(runtime, OPS.DOM_SET_TEXT, 'row1', 'Renamed row');
  assert.equal(await callWeb(runtime, OPS.DOM_GET_TEXT, 'row1'), 'Renamed row');
  assert.equal(runtime.idIndex.get('row1').value, 'Renamed row');

  // getText on a container returns the concatenated descendant text
  assert.match(await callWeb(runtime, OPS.DOM_GET_TEXT, 'box'), /New title/);
});

test('DOM.setAttr bind rewires state subscriptions and can be removed', async () => {
  const { runtime } = await startDom();
  const OPS = (await import('../core/platform.js')).WEB_OPS;
  await callWeb(runtime, OPS.DOM_CREATE, 'text', 'dynBound');
  await callWeb(runtime, OPS.DOM_SET_TEXT, 'dynBound', 'initial');
  await callWeb(runtime, OPS.DOM_APPEND, 'box', 'dynBound');
  await callWeb(runtime, OPS.DOM_SET_ATTR, 'dynBound', 'bind', 'status');
  // state 'status' already exists (string) and is now the source of truth
  assert.equal(runtime.idIndex.get('dynBound').value, runtime.state.get('status'));
  runtime.state.set('status', 'shared');
  assert.equal(runtime.idIndex.get('dynBound').value, 'shared');
  await callWeb(runtime, OPS.DOM_REMOVE_ATTR, 'dynBound', 'bind');
  assert.equal(runtime.idIndex.get('dynBound').bind, null);
  runtime.state.set('status', 'after-unbind');
  assert.equal(runtime.idIndex.get('dynBound').value, 'shared', 'unbound element no longer follows the state');
  // binding a boolean state to a text element is rejected before mutation
  runtime.state.define('flag', true);
  assert.throws(() => runtime._uiApi.web(OPS.DOM_SET_ATTR, 'dynBound', 'bind', 'flag'),
    (err) => err.code === ErrorCodes.UI_STATE_TYPE_MISMATCH);
  assert.equal(runtime.idIndex.get('dynBound').bind, null);
});

// --- dynamic event binding ----------------------------------------------------------

test('DOM.on attaches click/input/change handlers and notifies the renderer', async () => {
  const { runtime, renderer } = await startDom();
  const OPS = (await import('../core/platform.js')).WEB_OPS;

  await callWeb(runtime, OPS.DOM_APPEND, 'box', '<button id="dynBtn">Dynamic</button><input id="dynInput"/>');
  const dynBtn = runtime.idIndex.get('dynBtn');
  const dynInput = runtime.idIndex.get('dynInput');

  await callWeb(runtime, OPS.DOM_ON, 'dynBtn', 'click', 'onDynClick');
  assert.equal(runtime.events.get(dynBtn, 'click').handler, 'onDynClick');
  assert.ok(renderer.boundEvents.some(([node, type]) => node === dynBtn && type === 'click'));
  assert.equal(await runtime.dispatch(dynBtn, 'click'), true);
  assert.equal(runtime.state.get('status'), 'dyn-click');

  await callWeb(runtime, OPS.DOM_ON, 'dynInput', 'input', 'onDynInput');
  assert.equal(runtime.events.get(dynInput, 'input').handler, 'onDynInput');
  runtime.handleInput(dynInput, 'abc');
  await waitFor(() => runtime.state.get('status') === 'dyn-input:abc');

  // change events on controls that report through onChange
  await callWeb(runtime, OPS.DOM_APPEND, 'box', '<checkbox id="dynCheck">Check me</checkbox>');
  const dynCheck = runtime.idIndex.get('dynCheck');
  await callWeb(runtime, OPS.DOM_ON, 'dynCheck', 'change', 'onDynToggle');
  assert.equal(await runtime.handleChange(dynCheck, true), true);
  assert.equal(runtime.state.get('status'), 'dyn-toggle:true');
  assert.equal(dynCheck.value, true);

  // rebinding the same event replaces the handler
  await callWeb(runtime, OPS.DOM_ON, 'dynBtn', 'click', 'rowClicked');
  assert.equal(runtime.events.get(dynBtn, 'click').handler, 'rowClicked');
  assert.equal(await runtime.dispatch(dynBtn, 'click'), true);
  assert.equal(runtime.state.get('status'), 'row-clicked');

  assert.throws(() => runtime._uiApi.web(OPS.DOM_ON, 'dynBtn', 'click', 'missingCallback'),
    (err) => err.code === ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND);
  assert.throws(() => runtime._uiApi.web(OPS.DOM_ON, 'dynBtn', '', 'onDynClick'),
    (err) => err.code === ErrorCodes.UI_API_ERROR);
  assert.throws(() => runtime._uiApi.web(OPS.DOM_ON, 'ghost', 'click', 'onDynClick'),
    (err) => err.code === ErrorCodes.UI_ELEMENT_NOT_FOUND);
});

test('removing a subtree tears down its events and state subscriptions', async () => {
  const { runtime } = await startDom();
  const OPS = (await import('../core/platform.js')).WEB_OPS;
  await callWeb(runtime, OPS.DOM_APPEND, 'box', '<text id="live" bind="status">x</text>');
  const live = runtime.idIndex.get('live');
  assert.equal(live.bind, 'status');
  runtime.state.set('status', 'one');
  assert.equal(live.value, 'one');
  await callWeb(runtime, OPS.DOM_REMOVE, 'live');
  // setting the state after removal must not throw or try to update the removed node
  runtime.state.set('status', 'two');
  assert.equal(live._active, false);
  assert.equal(runtime.state.get('status'), 'two');
  assert.equal(runtime.events.has(runtime.idIndex.get('btn'), 'click'), true);
});

test('mounted examples still boot after wiring the DOM API', async () => {
  const { runtime } = await startDom();
  assert.equal(runtime.started, true);
  assert.equal(runtime.idIndex.get('box').tag, 'column');
  assert.equal(runtime.errors.length, 0);
});
