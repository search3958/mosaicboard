import test from 'node:test';
import assert from 'node:assert/strict';

import { parseUi } from '../core/parser.js';
import { validateUiTree, walkElements } from '../core/validator.js';
import { ErrorCodes } from '../core/errors.js';
import { validateManifest } from '../core/runtime.js';
import { createMemoryRuntime, createExampleRuntime, errorFields } from './helpers.mjs';

function parseAndValidate(source, file = 'app/main.ui') {
  return validateUiTree(parseUi(source, { file }), { file });
}

const MANIFEST = (extra = {}) => JSON.stringify({ name: 'T', entry: { ui: 'app/main.ui', wren: 'app/main.wren' }, ...extra });

// --- Validator -----------------------------------------------------------------------

test('accepts every expressive component and annotates runtime fields', () => {
  const root = parseAndValidate(`<window title="E" primary="#B24A00" back="auto">
  <list id="l">
    <list-item id="li" to="details" size="16">Row</list-item>
    <list-item id="li2" bind="rowLabel" on-click="rowTapped"><badge id="b">3</badge></list-item>
    <list-item id="li3" toggle="menu">Toggle</list-item>
  </list>
  <accordion id="acc">
    <accordion-item id="ai" title="First" bind="firstOpen" on-change="firstToggled"><text>body</text></accordion-item>
    <accordion-item id="ai2" title="Second" open="true"><text>body</text></accordion-item>
  </accordion>
  <sidebar id="menu" bind="menuOpen" open="false" on-change="menuChanged" width="300"><text>menu</text></sidebar>
  <fab id="fab">
    <fab-actionid/>
  </fab>
  <tabs id="t" bind="tab" on-change="tabChanged">
    <tab value="a" panel="pa">A</tab>
    <tab value="b">B</tab>
  </tabs>
</window>`.replace('<fab-actionid/>', '<fab-action id="fa" label="New" on-click="newThing"/>'));
  const nodes = [];
  walkElements(root, (n) => nodes.push(n));
  const byId = (id) => nodes.find((n) => n.id === id);

  assert.equal(byId('li').to, 'details');
  assert.equal(byId('li2').to, null);
  assert.equal(byId('li3').toggle, 'menu');
  assert.equal(byId('ai').attrs.title, 'First');
  assert.equal(byId('ai').visible, false, 'accordion items start collapsed unless open="true"');
  assert.equal(byId('ai2').visible, true);
  assert.equal(byId('menu').visible, false, 'sidebars start closed');
  assert.equal(byId('t').bind, 'tab');
  assert.equal(byId('t').changeHandler, 'tabChanged');
  assert.equal(byId('fa').attrs.label, 'New');
  assert.equal(byId('li').tag, 'list-item');
});

test('expressive components reject invalid parents, attributes and missing values', () => {
  const cases = [
    ['<window><list-item>x</list-item></window>', ErrorCodes.UI_INVALID_CHILD, /<list-item> can only be used inside <list>/],
    ['<window><list><accordion-item title="x"/></list></window>', ErrorCodes.UI_INVALID_CHILD, /<list> only accepts <list-item> children/],
    ['<window><accordion><text>x</text></accordion></window>', ErrorCodes.UI_INVALID_CHILD, /<accordion> only accepts <accordion-item> children/],
    ['<window><accordion-item title="x"/></window>', ErrorCodes.UI_INVALID_CHILD, /can only be used inside <accordion>/],
    ['<window><accordion><accordion-item><text>x</text></accordion-item></accordion></window>', ErrorCodes.UI_MISSING_ATTRIBUTE, /requires attribute 'title'/],
    ['<window><tab value="a">A</tab></window>', ErrorCodes.UI_INVALID_CHILD, /<tab> can only be used inside <tabs>/],
    ['<window><tabs><tab>A</tab></tabs></window>', ErrorCodes.UI_MISSING_ATTRIBUTE, /requires attribute 'value'/],
    ['<window><tabs><tab value="a" panel="1bad">A</tab></tabs></window>', ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, /must be an element id/],
    ['<window><fab><fab-action/></fab></window>', ErrorCodes.UI_MISSING_ATTRIBUTE, /requires attribute 'label'/],
    ['<window><fab><fab-action id="x" label=""/></fab></window>', ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, /'label' on <fab-action> must not be empty/],
    ['<window><button toggle="1bad">x</button></window>', ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, /must be the id of|must be an element id/],
    ['<window><button to="not a screen">x</button></window>', ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, /must be a screen name/],
    ['<window primary="green">x</window>', ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, /'primary' on <window> must be a hex colour/],
    ['<window back="yes">x</window>', ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, /'back' on <window> must be "auto", "true" or "false"/],
    ['<window><accordion><accordion-item title="x" open="maybe"><text>y</text></accordion-item></accordion></window>', ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, /'open' on <accordion-item> must be "true" or "false"/],
  ];
  for (const [source, code, pattern] of cases) {
    assert.throws(() => parseAndValidate(source), (err) => {
      assert.equal(err.code, code, `${source} → ${err.code}: ${err.message}`);
      assert.match(err.message, pattern);
      return true;
    }, source);
  }
});

// --- manifest theme ---------------------------------------------------------------------

test('manifest theme accepts a hex primary and rejects everything else', () => {
  assert.equal(validateManifest(JSON.parse(MANIFEST({ theme: { primary: '#449966' } }))).theme.primary, '#449966');
  assert.equal(validateManifest(JSON.parse(MANIFEST({ theme: { primary: '#49c' } }))).theme.primary, '#49c');
  for (const theme of [{ primary: 'green' }, { primary: 123 }, { secondary: '#fff' }, [], '#fff']) {
    assert.throws(() => validateManifest(JSON.parse(MANIFEST({ theme }))), (err) => {
      assert.equal(err.code, ErrorCodes.MANIFEST_INVALID, JSON.stringify(theme));
      return true;
    });
  }
});

// --- Runtime: expressive app -------------------------------------------------------------

const APP_UI = `<window title="Expressive" primary="#3A6DF0" back="auto">
  <scroll>
    <list id="rows">
      <list-item id="rowDetails" to="details">Details</list-item>
      <list-item id="rowLabel" bind="rowLabel" on-click="rowTapped">Row</list-item>
      <list-item id="rowToggle" toggle="drawer">Open drawer</list-item>
    </list>
    <accordion>
      <accordion-item id="acc" title="More" on-change="accToggled"><text>body</text></accordion-item>
    </accordion>
    <sidebar id="drawer" bind="drawerOpen" on-change="drawerChanged"><text>drawer</text><list><list-item id="drawerClose" toggle="drawer">Close</list-item></list></sidebar>
    <tabs id="tabs" bind="tab" on-change="tabChanged">
      <tab value="one">One</tab>
      <tab value="two">Two</tab>
    </tabs>
    <fab id="fab" on-click="fabTapped"/>
  </scroll>
</window>`;

const DETAILS_UI = `<window title="Details" back="auto">
  <column><text id="detailsText" bind="detailsText">opened</text><button id="backBtn" on-click="goBack">Back</button></column>
</window>`;

const APP_WREN = `class App {
  construct new() {
    _accOpen = false
    UI.set("tab", "one")
  }
  rowTapped() { UI.set("rowLabel", "Tapped") }
  accToggled() { UI.set("tab", "two") }
  drawerChanged() {}
  tabChanged() {}
  goBack() { UI.back() }
  fabTapped() { UI.set("rowLabel", "from fab") }
}
`;

function expressiveRuntime() {
  return createMemoryRuntime({
    '/mem/manifest.json': MANIFEST({ screens: { details: 'app/details.ui' }, theme: { primary: '#B24A00' } }),
    '/mem/app/main.ui': APP_UI,
    '/mem/app/details.ui': DETAILS_UI,
    '/mem/app/main.wren': APP_WREN,
  });
}

test('expressive widgets boot with the right initial state and values', async () => {
  const ctx = expressiveRuntime();
  const { runtime } = ctx;
  await runtime.start(ctx.manifestUrl);
  assert.equal(runtime.errors.length, 0);
  assert.equal(runtime.idIndex.get('acc').visible, false);
  assert.equal(runtime.idIndex.get('drawer').visible, false);
  assert.equal(runtime.state.get('tab'), 'one');
  assert.equal(runtime.idIndex.get('tabs').value, 'one');
  assert.equal(runtime._uiGet('rowLabel'), 'Row');
  assert.equal(runtime._uiGet('acc'), 'false');
  assert.equal(runtime._uiGet('tabs'), 'one');
});

test('toggle attributes open and close a sidebar through bound state', async () => {
  const ctx = expressiveRuntime();
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);
  assert.equal(await runtime.dispatch(runtime.idIndex.get('rowToggle'), 'click'), true);
  assert.equal(runtime.state.get('drawerOpen'), true);
  assert.equal(runtime.idIndex.get('drawer').visible, true);
  assert.equal(runtime.errors.length, 0);
  const patches = renderer.updates.filter((u) => u.node.id === 'drawer');
  assert.ok(patches.some((u) => u.patch.visible === true), 'renderer received the visible patch');

  // The drawer closes itself from a row inside it.
  assert.equal(await runtime.dispatch(runtime.idIndex.get('drawerClose'), 'click'), true);
  assert.equal(runtime.state.get('drawerOpen'), false);
  assert.equal(runtime.idIndex.get('drawer').visible, false);

  // UI.show / UI.hide on the bound drawer drive the same state.
  runtime._uiApi.show('drawer');
  assert.equal(runtime.state.get('drawerOpen'), true);
  runtime._uiApi.hide('drawer');
  assert.equal(runtime.state.get('drawerOpen'), false);
  assert.equal(runtime.errors.length, 0);
});

test('accordion items toggle themselves and report on-change', async () => {
  const ctx = expressiveRuntime();
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);
  const acc = runtime.idIndex.get('acc');
  // The renderer reports the header press as a change with the new open state.
  assert.equal(await runtime.handleChange(acc, true), true);
  assert.equal(acc.visible, true);
  assert.equal(runtime._uiGet('acc'), 'true');
  // on-change handler ran (it switches the tab state).
  assert.equal(runtime.state.get('tab'), 'two');

  runtime._uiApi.hide('acc');
  assert.equal(acc.visible, false);
  assert.equal(runtime._uiGet('acc'), 'false');
  runtime._uiApi.show('acc');
  assert.equal(acc.visible, true);

  // UI.set on the boolean value expands it and patches the renderer.
  runtime._uiApi.set('acc', 'false', 'bool');
  assert.equal(acc.visible, false);
  assert.ok(renderer.updates.some((u) => u.node === acc && u.patch.visible === false));
  assert.equal(runtime.errors.length, 0);
});

test('list items and buttons navigate with to="screen" and back undoes it', async () => {
  const ctx = expressiveRuntime();
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);
  assert.equal(await runtime.dispatch(runtime.idIndex.get('rowDetails'), 'click'), true);
  assert.equal(runtime.currentScreen, 'details');
  assert.equal(runtime.tree.attrs.title, 'Details');
  assert.deepEqual(runtime.history, ['main']);
  assert.equal(renderer.mounts.length, 2);
  assert.equal(renderer.mounts[1].attrs.title, 'Details');

  // The back button in the Wren handler reverses the navigation.
  assert.equal(await runtime.dispatch(runtime.idIndex.get('backBtn'), 'click'), true);
  assert.equal(runtime.currentScreen, 'main');
  assert.deepEqual(runtime.history, []);
  assert.equal(runtime.errors.length, 0);
});

test('tab changes update the bound value and the panel state', async () => {
  const ctx = expressiveRuntime();
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);
  assert.equal(await runtime.handleChange(runtime.idIndex.get('tabs'), 'two'), true);
  assert.equal(runtime.state.get('tab'), 'two');
  assert.equal(runtime._uiGet('tabs'), 'two');
  runtime._uiApi.set('tabs', 'one', 'string');
  assert.equal(runtime.state.get('tab'), 'one');
  assert.ok(renderer.updates.some((u) => u.node === runtime.idIndex.get('tabs') && u.patch.value === 'one'));
  assert.equal(runtime.errors.length, 0);
});

test('a toggle that points at nothing reports an error instead of failing silently', async () => {
  const ctx = createMemoryRuntime({
    '/mem/manifest.json': MANIFEST(),
    '/mem/app/main.ui': '<window><column><button id="b" toggle="missing">x</button></column></window>',
    '/mem/app/main.wren': 'class App { construct new() {} }',
  });
  const { runtime } = ctx;
  await runtime.start(ctx.manifestUrl);
  assert.equal(await runtime.dispatch(runtime.idIndex.get('b'), 'click'), false);
  assert.equal(runtime.errors.length, 1);
  assert.equal(runtime.errors[0].code, ErrorCodes.UI_ELEMENT_NOT_FOUND);
  assert.match(runtime.errors[0].message, /toggle="missing"/);
});

test('navigating to an unknown screen from to="..." reports a navigate error', async () => {
  const ctx = createMemoryRuntime({
    '/mem/manifest.json': MANIFEST(),
    '/mem/app/main.ui': '<window><column><button id="b" to="nowhere">x</button></column></window>',
    '/mem/app/main.wren': 'class App { construct new() {} }',
  });
  const { runtime } = ctx;
  await runtime.start(ctx.manifestUrl);
  assert.equal(await runtime.dispatch(runtime.idIndex.get('b'), 'click'), false);
  assert.equal(runtime.errors.length, 1);
  assert.equal(runtime.errors[0].code, ErrorCodes.UI_SCREEN_NOT_FOUND);
});

// --- Examples ---------------------------------------------------------------------------

test('expressive example boots, switches tabs and navigates', async () => {
  const ctx = createExampleRuntime('expressive');
  const { runtime } = ctx;
  await runtime.start(ctx.manifestUrl);
  assert.equal(runtime.errors.length, 0);
  assert.equal(runtime.tree.attrs.title, 'Expressive');
  assert.equal(runtime.state.get('view'), 'overview');
  assert.equal(runtime.state.get('motionOpen'), false);
  assert.equal(runtime.state.get('menuOpen'), false);
  assert.equal(runtime.idIndex.get('menu').visible, false);
  assert.equal(runtime.idIndex.get('panelMotion').visible, true, 'panels start visible in the tree; the renderer collapses the inactive ones');

  assert.equal(await runtime.handleChange(runtime.idIndex.get('viewTabs'), 'controls'), true);
  assert.equal(runtime.state.get('view'), 'controls');
  assert.equal(runtime.state.get('status'), 'View: controls');

  assert.equal(await runtime.dispatch(runtime.idIndex.get('openFromButton'), 'click'), true);
  assert.equal(runtime.currentScreen, 'details');
  assert.equal(runtime.tree.attrs.primary, '#3A6DF0');
  assert.equal(await runtime.dispatch(runtime.idIndex.get('goBack'), 'click'), true);
  assert.equal(runtime.currentScreen, 'main');
  assert.equal(runtime.errors.length, 0);
});

test('brand-theme example carries the manifest primary and works', async () => {
  const ctx = createExampleRuntime('brand-theme');
  const { runtime } = ctx;
  await runtime.start(ctx.manifestUrl);
  assert.equal(runtime.errors.length, 0);
  assert.equal(runtime.manifest.theme.primary, '#B24A00');
  assert.equal(await runtime.dispatch(runtime.idIndex.get('brandAction'), 'click'), true);
  assert.equal(runtime.state.get('brandStatus'), 'Primary action pressed');
  assert.equal(await runtime.handleChange(runtime.idIndex.get('brandCheck'), true), true);
  assert.equal(runtime.state.get('brandStatus'), 'Checkbox: true');
  assert.equal(await runtime.dispatch(runtime.idIndex.get('brandFab'), 'click'), true);
  assert.equal(runtime.state.get('brandStatus'), 'FAB pressed');
});

test('expressive example errors stay reportable through errorFields', async () => {
  const ctx = createMemoryRuntime({
    '/mem/manifest.json': MANIFEST(),
    '/mem/app/main.ui': '<window><list><list-item to="x">row</list-item></list></window>',
    '/mem/app/main.wren': 'class App { construct new() {} }',
  });
  const { runtime } = ctx;
  await runtime.start(ctx.manifestUrl);
  await runtime.dispatch(runtime.idIndex && runtime.tree.children[0].children[0], 'click');
  assert.equal(runtime.errors.length, 1);
  const fields = errorFields(runtime.errors[0]);
  assert.equal(fields.code, ErrorCodes.UI_SCREEN_NOT_FOUND);
  assert.match(fields.message, /unknown screen 'x'/);
});
